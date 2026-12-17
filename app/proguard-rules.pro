# Keep Shizuku UserService entry point and AIDL stub for release builds.
-keep class com.batterymonitor.hyper.shizuku.ShellUserService { *; }
-keep class com.batterymonitor.hyper.shizuku.IShellService { *; }
-keep class com.batterymonitor.hyper.shizuku.IShellService$Stub { *; }
