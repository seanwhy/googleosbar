<#
.SYNOPSIS
Zero-dependency, zero-admin Windows cursor & click activity telemetry daemon (port 19880).

.DESCRIPTION
Uses user32.GetCursorPos + GetAsyncKeyState and System.Net.Sockets.TcpListener
(so no administrator rights or `netsh http add urlacl` reservations are needed).
Compatible with RDP and remote desktop sessions.
#>
param(
    [int]$Port = 19880,
    [string]$DeviceId = ""
)

$ErrorActionPreference = "Stop"

$source = @"
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

namespace BentoBarTelemetry {
    [StructLayout(LayoutKind.Sequential)]
    public struct POINT {
        public int X;
        public int Y;
    }

    public sealed class WinInputActivityServer {
        [DllImport("user32.dll")]
        private static extern bool GetCursorPos(out POINT lpPoint);

        [DllImport("user32.dll")]
        private static extern short GetAsyncKeyState(int vKey);

        private readonly int _port;
        private readonly string _deviceId;
        private readonly object _lock = new object();
        private readonly Stopwatch _sw = Stopwatch.StartNew();
        private readonly Queue<KeyValuePair<long, double>> _deltas = new Queue<KeyValuePair<long, double>>();

        private long _lastMoveMs = -1;
        private long _lastClickMs = -1;
        private int _lastX = int.MinValue;
        private int _lastY = int.MinValue;
        private double _pendingPx = 0.0;
        private long _pendingSinceMs = 0;
        private bool _prevDown = false;
        private volatile bool _running = true;
        private TcpListener _listener;

        public WinInputActivityServer(int port, string deviceId) {
            _port = port;
            _deviceId = deviceId ?? "";
        }

        public void Run() {
            var pollThread = new Thread(PollLoop) { IsBackground = true, Name = "win-cursor-poll" };
            pollThread.Start();

            _listener = new TcpListener(IPAddress.Any, _port);
            _listener.Start();
            Console.WriteLine("Windows input activity daemon (PowerShell) listening on 0.0.0.0:" + _port);

            while (_running) {
                try {
                    var client = _listener.AcceptTcpClient();
                    ThreadPool.QueueUserWorkItem(_ => HandleClient(client));
                } catch (SocketException) {
                    if (!_running) break;
                } catch {
                    if (!_running) break;
                }
            }
        }

        public void Stop() {
            _running = false;
            try { if (_listener != null) _listener.Stop(); } catch { }
        }

        private void PollLoop() {
            POINT pt;
            while (_running) {
                try {
                    if (GetCursorPos(out pt)) {
                        long now = _sw.ElapsedMilliseconds;
                        bool down = ((GetAsyncKeyState(0x01) & 0x8000) != 0)
                                 || ((GetAsyncKeyState(0x02) & 0x8000) != 0)
                                 || ((GetAsyncKeyState(0x04) & 0x8000) != 0);
                        lock (_lock) {
                            if (_lastX != int.MinValue) {
                                int dx = pt.X - _lastX;
                                int dy = pt.Y - _lastY;
                                if (dx != 0 || dy != 0) {
                                    double dist = Math.Sqrt((double)dx * dx + (double)dy * dy);
                                    _lastX = pt.X;
                                    _lastY = pt.Y;
                                    if (now - _pendingSinceMs > 350) {
                                        _pendingPx = 0.0;
                                        _pendingSinceMs = now;
                                    }
                                    _pendingPx += dist;
                                    _deltas.Enqueue(new KeyValuePair<long, double>(now, dist));
                                    TrimDeltasLocked(now);
                                    if (dist >= 3.0 || _pendingPx >= 5.0) {
                                        _lastMoveMs = now;
                                        _pendingPx = 0.0;
                                    }
                                }
                            } else {
                                _lastX = pt.X;
                                _lastY = pt.Y;
                                _pendingSinceMs = now;
                            }

                            if (down && !_prevDown) {
                                _lastClickMs = now;
                                _lastMoveMs = now;
                            }
                            _prevDown = down;
                        }
                    }
                } catch { }
                Thread.Sleep(30);
            }
        }

        private double TrimDeltasLocked(long nowMs) {
            long cutoff = nowMs - 350;
            while (_deltas.Count > 0 && _deltas.Peek().Key < cutoff) {
                _deltas.Dequeue();
            }
            double total = 0.0;
            foreach (var item in _deltas) total += item.Value;
            return total;
        }

        private static string EscapeJson(string s) {
            if (string.IsNullOrEmpty(s)) return "";
            var sb = new StringBuilder(s.Length);
            foreach (char c in s) {
                if (c == '\\') sb.Append("\\\\");
                else if (c == '"') sb.Append("\\\"");
                else if (c >= ' ') sb.Append(c);
            }
            return sb.ToString();
        }

        private string BuildSnapshotJson() {
            long now = _sw.ElapsedMilliseconds;
            long cursorAge;
            long clickAge;
            int deltaPx;
            lock (_lock) {
                cursorAge = _lastMoveMs >= 0 ? Math.Max(0L, now - _lastMoveMs) : 999999L;
                clickAge = _lastClickMs >= 0 ? Math.Max(0L, now - _lastClickMs) : 999999L;
                deltaPx = (int)Math.Round(TrimDeltasLocked(now));
            }
            string movingStr = cursorAge <= 1000 ? "true" : "false";
            return "{\"ok\":true,\"deviceId\":\"" + EscapeJson(_deviceId)
                + "\",\"platform\":\"windows\",\"cursorMoveAgeMs\":" + cursorAge
                + ",\"trackpadAgeMs\":999999,\"clickAgeMs\":" + clickAge
                + ",\"scrollAgeMs\":999999,\"cursorDeltaPx\":" + deltaPx
                + ",\"trackpadGesture\":false,\"cursorMoving\":" + movingStr
                + ",\"trackpadActive\":false,\"permissionMode\":\"user32_poll\",\"uptimeMs\":" + now + "}";
        }

        private void HandleClient(TcpClient client) {
            using (client) {
                client.NoDelay = true;
                client.ReceiveTimeout = 60000;
                client.SendTimeout = 5000;
                var stream = client.GetStream();
                var reader = new StreamReader(stream, Encoding.ASCII, false, 1024, true);

                while (_running) {
                    string reqLine;
                    try {
                        reqLine = reader.ReadLine();
                    } catch {
                        break;
                    }
                    if (string.IsNullOrEmpty(reqLine)) break;

                    string connHeader = "";
                    while (true) {
                        string h;
                        try { h = reader.ReadLine(); } catch { h = null; }
                        if (h == null) return;
                        if (h.Length == 0) break;
                        int colon = h.IndexOf(':');
                        if (colon > 0) {
                            string name = h.Substring(0, colon).Trim();
                            if (name.Equals("Connection", StringComparison.OrdinalIgnoreCase)) {
                                connHeader = h.Substring(colon + 1).Trim().ToLowerInvariant();
                            }
                        }
                    }

                    string[] parts = reqLine.Split(' ');
                    string method = parts.Length > 0 ? parts[0].ToUpperInvariant() : "GET";
                    string rawPath = parts.Length > 1 ? parts[1] : "/";
                    int qIdx = rawPath.IndexOf('?');
                    string path = qIdx >= 0 ? rawPath.Substring(0, qIdx) : rawPath;
                    bool keepAlive = !connHeader.Contains("close");

                    int statusCode = 404;
                    string statusText = "Not Found";
                    string body = "{\"ok\":false,\"error\":\"not found\"}";
                    if (method == "GET" && (path == "/api/input/activity" || path == "/health")) {
                        statusCode = 200;
                        statusText = "OK";
                        body = BuildSnapshotJson();
                    }

                    byte[] bodyBytes = Encoding.UTF8.GetBytes(body);
                    string headerText = "HTTP/1.1 " + statusCode + " " + statusText + "\r\n"
                        + "Content-Type: application/json; charset=utf-8\r\n"
                        + "Content-Length: " + bodyBytes.Length + "\r\n"
                        + "Connection: " + (keepAlive ? "keep-alive" : "close") + "\r\n\r\n";
                    byte[] headerBytes = Encoding.ASCII.GetBytes(headerText);
                    try {
                        stream.Write(headerBytes, 0, headerBytes.Length);
                        stream.Write(bodyBytes, 0, bodyBytes.Length);
                        stream.Flush();
                    } catch {
                        break;
                    }
                    if (!keepAlive) break;
                }
            }
        }
    }
}
"@

Add-Type -TypeDefinition $source -Language CSharp
$server = New-Object BentoBarTelemetry.WinInputActivityServer($Port, $DeviceId)
try {
    $server.Run()
} finally {
    $server.Stop()
}
