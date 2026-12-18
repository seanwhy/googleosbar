package com.meridian11.books.bentobar.gesture;

oneway interface IGestureCallback {
    void onGesture(int gestureType, int activeFingers, float dxMm, float dyMm, long timestampUs);
    void onStatusChanged(boolean running, String devicePath, String deviceName, String error);
}
