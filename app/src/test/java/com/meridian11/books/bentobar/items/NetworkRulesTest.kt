package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.hardware.ShellResult
import com.meridian11.books.bentobar.hardware.ShellRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkRulesTest {
    @After
    fun tearDown() {
        NetworkDiagController.resetForTest()
    }

    @Test
    fun parsesWifi6RadioWithConnectInfoWidth() {
        val status = """
            Wifi is enabled
            Wifi is connected to "LabNet-5G"
            WifiInfo: SSID: "LabNet-5G", BSSID: 02:11:22:33:44:55, Wi-Fi standard: 11ax, RSSI: -48, Link speed: 2161Mbps, Tx Link speed: 2161Mbps, Rx Link speed: 1921Mbps, Frequency: 5180MHz, Supplicant state: COMPLETED
        """.trimIndent()
        val connectInfo = """
            ssid: LabNet-5G
            dot11mode: DOT11_MODE_11AX
            freq: 5180
            ch_width: 160MHz
            signal: -48dBm
            tx_bit_rate: 24019
            rx_bit_rate: 19210
        """.trimIndent()

        val radio = NetworkRules.parseWifiRadio(status, connectInfo)
        assertTrue(radio.connected)
        assertEquals("LabNet-5G", radio.ssid)
        assertEquals("Wi-Fi 6", radio.generationLabel)
        assertEquals("5 GHz", radio.bandLabel)
        assertEquals(36, radio.channel)
        assertEquals(160, radio.channelWidthMhz)
        assertEquals(-48, radio.rssiDbm)
        assertEquals(4, radio.signalLevel)
        assertEquals(2161, radio.txLinkMbps)
        assertEquals(1921, radio.rxLinkMbps)
    }

    @Test
    fun parsesWifi6EAndWifi7AndFallbackBandwidth() {
        val status6e = """WifiInfo: SSID: "Office6E", Wi-Fi standard: 11ax, RSSI: -62, Tx Link speed: 1200Mbps, Rx Link speed: 1080Mbps, Frequency: 6115MHz, Supplicant state: COMPLETED"""
        val r6e = NetworkRules.parseWifiRadio(status6e, "", dumpsysBw = "bw=3")
        assertEquals("Wi-Fi 6E", r6e.generationLabel)
        assertEquals("6 GHz", r6e.bandLabel)
        assertEquals(33, r6e.channel)
        assertEquals(160, r6e.channelWidthMhz)
        assertEquals(3, r6e.signalLevel)

        val status7 = """WifiInfo: SSID: "Fast7", Wi-Fi standard: 11be, RSSI: -72, Tx Link speed: 2882Mbps, Rx Link speed: 2882Mbps, Frequency: 5745MHz, Supplicant state: COMPLETED"""
        val r7 = NetworkRules.parseWifiRadio(status7, "", dumpsysBw = "bw=5")
        assertEquals("Wi-Fi 7", r7.generationLabel)
        assertEquals("5 GHz", r7.bandLabel)
        assertEquals(149, r7.channel)
        assertEquals(320, r7.channelWidthMhz)
        assertEquals(2, r7.signalLevel)

        val disconnected = """WifiInfo: SSID: <unknown ssid>, Wi-Fi standard: 11ax, RSSI: -127, Tx Link speed: -1Mbps, Rx Link speed: -1Mbps, Frequency: -1MHz, Supplicant state: DISCONNECTED"""
        val rOff = NetworkRules.parseWifiRadio(disconnected, "")
        assertFalse(rOff.connected)
        assertEquals("", rOff.ssid)
    }

    @Test
    fun parsesProcNetDevAndDiffsRatesWithoutVirtualNoise() {
        val dev1 = """
            Inter-|   Receive                                                |  Transmit
             face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
                lo: 50000 10 0 0 0 0 0 0 50000 10 0 0 0 0 0 0
            dummy0: 0 0 0 0 0 0 0 0 100 1 0 0 0 0 0 0
             wlan0: 1000000 100 0 0 0 0 0 0 200000 50 0 0 0 0 0 0
              tun0: 800000 80 0 0 0 0 0 0 100000 40 0 0 0 0 0 0
            tailscale0: 50000 20 0 0 0 0 0 0 30000 15 0 0 0 0 0 0
              eth0: 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0
        """.trimIndent()
        val dev2 = """
             wlan0: 1004000 104 0 0 0 0 0 0 201000 52 0 0 0 0 0 0
              tun0: 802000 82 0 0 0 0 0 0 100500 41 0 0 0 0 0 0
            tailscale0: 50000 20 0 0 0 0 0 0 30000 15 0 0 0 0 0 0
              eth0: 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0
        """.trimIndent()
        val opers = NetworkRules.parseOperStates(
            """
            wlan0=up flags=0x1003
            tun0=unknown flags=0x11
            tailscale0=unknown flags=0x11
            eth0=down flags=0x1002
            """.trimIndent()
        )
        val c1 = NetworkRules.parseProcNetDev(dev1)
        val c2 = NetworkRules.parseProcNetDev(dev2)
        assertFalse(c1.any { it.name == "lo" || it.name == "dummy0" })

        val rates = NetworkRules.diffIfaceRates(c1, c2, dtMs = 2000L, operStates = opers)
        assertEquals(listOf("wlan0", "eth0", "tailscale0", "tun0"), rates.map { it.name })
        val wlan = rates.first { it.name == "wlan0" }
        assertTrue(wlan.up)
        assertEquals(2000.0, wlan.rxRateBps, 0.1)
        assertEquals(500.0, wlan.txRateBps, 0.1)
        assertTrue(rates.first { it.name == "tun0" }.up)
        assertFalse(rates.first { it.name == "eth0" }.up)
    }

    @Test
    fun parsesBpfUidStatsAndComputesTopAppRates() {
        val bpf1 = """
            # WARNING!! The output is for debug purpose only
            10123: {100,500000,50,100000,}
            1010123: {10,10000,5,2000,}
            10124: {20,20000,10,5000,}
            0: {50,40000,10,1000,}
        """.trimIndent()
        val bpf2 = """
            10123: {120,540000,55,110000,}
            1010123: {12,12000,6,3000,}
            10124: {21,21000,10,5000,}
            0: {50,40000,10,1000,}
        """.trimIndent()
        val pm = """
            package:com.example.browser uid:10123,1010123
            package:com.example.sync uid:10124
        """.trimIndent()
        val map1 = NetworkRules.parseBpfUidStats(bpf1)
        val map2 = NetworkRules.parseBpfUidStats(bpf2)
        val uidToPkg = NetworkRules.parsePmPackagesUid(pm)
        val top = NetworkRules.diffUidRates(map1, map2, dtMs = 1000L, uidToPkg = uidToPkg)
        assertEquals(2, top.size)
        assertEquals("com.example.browser", top[0].pkg)
        assertEquals(42000.0, top[0].rxBps, 0.1)
        assertEquals(11000.0, top[0].txBps, 0.1)
        assertTrue(top[0].stoppable)
        assertEquals("com.example.sync", top[1].pkg)
    }

    @Test
    fun parsesSsListenersAndDetectsWirelessAdbPort() {
        val listen = """
            State   Recv-Q Send-Q Local Address:Port Peer Address:Port Process
            LISTEN  0      128    127.0.0.1:5555     0.0.0.0:*         users:(("adbd",pid=100,fd=11))
            LISTEN  0      4      *:41234            *:*               users:(("adbd",pid=100,fd=22))
            LISTEN  0      128    127.0.0.1:2222     0.0.0.0:*         users:(("terminal",pid=200,fd=8))
            LISTEN  0      128    127.0.0.1:8080     0.0.0.0:*         users:(("proxy",pid=300,fd=9))
            LISTEN  0      5      127.0.0.1:53       0.0.0.0:*         users:(("dnsmasq",pid=400,fd=5))
        """.trimIndent()
        val summary = NetworkRules.parseSsOutput("tcp_estab=12 udp=9 listen=5", listen, adbTcpProp = "5555")
        assertEquals(12, summary.tcpEstab)
        assertEquals(9, summary.udpCount)
        assertEquals(5, summary.listenCount)
        assertEquals(41234, summary.wirelessAdbPort)
        assertEquals(5555, summary.loopbackAdbPort)
        assertEquals("ADB", summary.listeners.first { it.port == 41234 }.tag)
        assertEquals("SSH", summary.listeners.first { it.port == 2222 }.tag)
        assertEquals("Proxy", summary.listeners.first { it.port == 8080 }.tag)
        assertEquals("DNS", summary.listeners.first { it.port == 53 }.tag)
        assertEquals("192.0.2.10:41234", NetworkRules.formatAdbEndpoint("192.0.2.10", summary.wirelessAdbPort))
    }

    @Test
    fun parsesPingOutputsAndResolvesDistinctPublicHop() {
        val okPing = """
            PING 1.1.1.1 (1.1.1.1) 56(84) bytes of data.
            3 packets transmitted, 3 received, 0% packet loss, time 401ms
            rtt min/avg/max/mdev = 13.249/13.540/14.118/0.429 ms
        """.trimIndent()
        val res = NetworkRules.parsePingOutput("1.1.1.1", 0, okPing)
        assertTrue(res.reachable)
        assertEquals(13.540, res.avgMs!!, 0.001)
        assertEquals(0.429, res.jitterMs!!, 0.001)
        assertEquals(0, res.lossPct)

        val failPing = NetworkRules.parsePingOutput("198.51.100.99", 1, "3 packets transmitted, 0 received, 100% packet loss")
        assertFalse(failPing.reachable)
        assertEquals(100, failPing.lossPct)

        assertEquals("1.1.1.1", NetworkRules.resolvePublicHopTarget(listOf("192.168.1.1"), "192.168.1.1"))
        assertEquals("8.8.8.8", NetworkRules.resolvePublicHopTarget(listOf("8.8.8.8", "192.168.1.1"), "192.168.1.1"))
    }

    @Test
    fun validatesHostsPrivateDnsAndCommandsStrictly() {
        assertTrue(NetworkRules.isValidHost("198.51.100.5"))
        assertTrue(NetworkRules.isValidHost("2001:db8::1"))
        assertTrue(NetworkRules.isValidHost("nas.local"))
        assertFalse(NetworkRules.isValidHost("1.1.1.1; rm -rf /"))
        assertFalse(NetworkRules.isValidHost("$(id)"))
        assertFalse(NetworkRules.isValidHost(""))

        assertTrue(NetworkRules.isValidPrivateDnsHost("dns.google"))
        assertFalse(NetworkRules.isValidPrivateDnsHost("1.1.1.1"))
        assertFalse(NetworkRules.isValidPrivateDnsHost("bad;cmd.com"))

        assertNotNull(NetworkRules.buildSetPrivateDnsCmd(NetworkRules.PrivateDnsMode.OFF))
        assertNotNull(NetworkRules.buildSetPrivateDnsCmd(NetworkRules.PrivateDnsMode.OPPORTUNISTIC))
        assertEquals(
            "settings put global private_dns_specifier dns.google; settings put global private_dns_mode hostname",
            NetworkRules.buildSetPrivateDnsCmd(NetworkRules.PrivateDnsMode.HOSTNAME, "dns.google"),
        )
        assertNull(NetworkRules.buildSetPrivateDnsCmd(NetworkRules.PrivateDnsMode.HOSTNAME, "bad;host"))
        assertNull(NetworkRules.buildForceStopCmd("com.android.settings"))
        assertNull(NetworkRules.buildForceStopCmd("com.android.phone"))
        assertEquals("am force-stop com.example.app", NetworkRules.buildForceStopCmd("com.example.app"))

        val proxy = NetworkRules.parseProxy("HttpProxy: [127.0.0.1] 8080 xl=localhost", "null")
        assertTrue(proxy.enabled)
        assertEquals("127.0.0.1:8080", proxy.label)
        val exit = NetworkRules.parseExitIpOutput("via_proxy=1\nexit_ip=203.0.113.42\n")
        assertEquals("203.0.113.42", exit.ip)
        assertTrue(exit.viaProxy)
        assertEquals("", NetworkRules.parseExitIpOutput("exit_ip=not-an-ip").ip)
    }

    @Test
    fun formatBarTextAndLinkFullValueWorkAsExpected() {
        assertEquals("14ms", NetworkRules.formatBarText("rtt", 0.0, 0.0, 13.7, -45, true))
        assertEquals("--ms", NetworkRules.formatBarText("rtt", 0.0, 0.0, null, -45, true))
        assertEquals("-45dBm", NetworkRules.formatBarText("rssi", 0.0, 0.0, 14.0, -45, true))
        assertEquals("--", NetworkRules.formatBarText("rssi", 0.0, 0.0, 14.0, -45, false))

        val link = LinkRules.Link(
            addresses = listOf("192.0.2.10", "2001:db8:85a3:0:8a2e:370:7334:7f3e"),
            gateways = listOf("192.0.2.1"),
            dns = listOf("192.0.2.1", "2001:4860:4860::8888"),
            privateDns = true,
            privateDnsHost = "dns.google",
        )
        assertEquals("192.0.2.10", LinkRules.fullValue(link, LinkRules.Field.IPV4))
        assertEquals("2001:db8:85a3:0:8a2e:370:7334:7f3e", LinkRules.fullValue(link, LinkRules.Field.IPV6))
        assertEquals("192.0.2.1", LinkRules.fullValue(link, LinkRules.Field.GATEWAY))
        assertEquals("192.0.2.1, 2001:4860:4860::8888", LinkRules.fullValue(link, LinkRules.Field.DNS))
        assertEquals("dns.google", LinkRules.fullValue(link, LinkRules.Field.PRIVATE_DNS))
    }

    @Test
    fun controllerParsesFastProbeWithFakeRunner() {
        val calls = mutableListOf<String>()
        NetworkDiagController.setRunnerForTest(object : ShellRunner {
            override fun run(script: String, timeoutMs: Long): ShellResult {
                calls.add(script)
                return when {
                    script.contains("===WIFI_STATUS===") -> ShellResult(
                        0,
                        """
                        ===META===
                        su_ok=1
                        adb_tcp_port=5555
                        pdns_mode=opportunistic
                        pdns_spec=null
                        http_proxy=null
                        gw_v4=192.0.2.1
                        ip_v4=192.0.2.10
                        ===WIFI_STATUS===
                        Wifi is connected to "LabNet"
                        WifiInfo: SSID: "LabNet", Wi-Fi standard: 11ax, RSSI: -50, Tx Link speed: 1200Mbps, Rx Link speed: 1100Mbps, Frequency: 5180MHz, Supplicant state: COMPLETED
                        ===WIFI_INFO===
                        ch_width: 80MHz
                        ===WIFI_BW===
                        ===NET_DEV===
                         wlan0: 50000 10 0 0 0 0 0 0 10000 5 0 0 0 0 0 0
                        ===OPERSTATES===
                        wlan0=up flags=0x1003
                        ===BPF_UID===
                        10123: {10,10000,5,2000,}
                        ===SS_COUNTS===
                        tcp_estab=4 udp=2 listen=1
                        ===SS_LISTEN===
                        LISTEN 0 4 *:41234 *:* users:(("adbd",pid=100,fd=1))
                        ===CONN_PROXY===
                        HttpProxy: [127.0.0.1] 8080
                        """.trimIndent(),
                        "",
                    )
                    script.contains("pm list packages") -> ShellResult(0, "package:com.example.demo uid:10123", "")
                    script.contains("===HOP_GW===") -> ShellResult(
                        0,
                        """
                        ===HOP_GW===
                        target=192.0.2.1
                        rtt min/avg/max/mdev = 1.0/2.0/3.0/0.5 ms
                        3 packets transmitted, 3 received, 0% packet loss
                        rc=0
                        ===HOP_PUB===
                        target=1.1.1.1
                        rtt min/avg/max/mdev = 10.0/12.0/14.0/1.0 ms
                        3 packets transmitted, 3 received, 0% packet loss
                        rc=0
                        """.trimIndent(),
                        "",
                    )
                    else -> ShellResult(0, "OK", "")
                }
            }
        })

        NetworkDiagController.refreshFast()
        NetworkDiagController.probeLatency()

        val snap = NetworkDiagController.snapshot.value
        assertTrue(snap.suGranted)
        assertEquals("LabNet", snap.wifiRadio.ssid)
        assertEquals(80, snap.wifiRadio.channelWidthMhz)
        assertEquals("192.0.2.10:41234", snap.adbWirelessEndpoint)
        assertEquals("127.0.0.1:8080", snap.proxy.label)
        assertEquals(2.0, snap.latency.gateway?.avgMs ?: 0.0, 0.01)
        assertEquals(12.0, snap.latency.publicDns?.avgMs ?: 0.0, 0.01)
        assertTrue(calls.any { it.contains("pm list packages -U") })
    }
}
