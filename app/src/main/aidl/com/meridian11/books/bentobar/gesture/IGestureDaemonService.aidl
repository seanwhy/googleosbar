package com.meridian11.books.bentobar.gesture;

import com.meridian11.books.bentobar.gesture.GestureConfig;
import com.meridian11.books.bentobar.gesture.IGestureCallback;

interface IGestureDaemonService {
    void start(in GestureConfig config, IGestureCallback callback);
    void updateConfig(in GestureConfig config);
    void setPaused(boolean paused);
    void stop();
    void destroy();
    boolean triggerTest(int gestureType);
    String probeDevices();
    String getStatus();
    void registerClientDeathToken(IBinder token);
}
