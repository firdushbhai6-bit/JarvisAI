package com.jarvis.ai.shizuku;

// Typed privileged operations exposed to the Shizuku user service.
// SECURITY MODEL: there is deliberately NO generic "run this command"
// method here. Every method runs one fixed, hard-coded command template
// inside JarvisPrivilegedService; the app side (ShizukuManager) can only
// reach these through validated ShizukuAction entries. Model output can
// select a named action but can never inject shell text.
interface IJarvisPrivilegedService {

    void destroy() = 16777114; // Destroy method defined by Shizuku server

    String ping() = 1;
    int forceStopPackage(String packageName) = 2;
    int clearPackageData(String packageName) = 3;
    int setWifiEnabled(boolean enabled) = 4;
    int setBluetoothEnabled(boolean enabled) = 5;
    int setAirplaneModeEnabled(boolean enabled) = 6;
    int setMobileDataEnabled(boolean enabled) = 7;
    int setLocationEnabled(boolean enabled) = 8;
    int setNightModeEnabled(boolean enabled) = 9;
    int setBatterySaverEnabled(boolean enabled) = 10;
    int setScreenTimeoutMs(int timeoutMs) = 11;
}
