package com.jarvis.ai.shizuku;

// Typed privileged operations exposed to the Shizuku user service.
// SECURITY MODEL: there is deliberately NO generic "run this command"
// method here. Every method runs one fixed, hard-coded command template
// inside JarvisPrivilegedService; the app side (ShizukuManager) can only
// reach these through validated ShizukuAction entries. Model output can
// select a named action but can never inject shell text.
interface IJarvisPrivilegedService {

    // Reserved destroy method (transaction code defined by Shizuku server).
    void destroy() = 16777114;

    String ping();

    int forceStopPackage(String packageName);
    int clearPackageData(String packageName);
    int setWifiEnabled(boolean enabled);
    int setBluetoothEnabled(boolean enabled);
    int setAirplaneModeEnabled(boolean enabled);
    int setMobileDataEnabled(boolean enabled);
    int setLocationEnabled(boolean enabled);
    int setNightModeEnabled(boolean enabled);
    int setBatterySaverEnabled(boolean enabled);
    int setScreenTimeoutMs(int timeoutMs);
}
