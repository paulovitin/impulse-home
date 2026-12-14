-keep class com.havalh6.viewer.MediaNotificationListener
# Shizuku loads the reboot user service by class name in its own process.
-keep class com.havalh6.viewer.GwmRebootService { public <init>(); public *; }
-keep class com.havalh6.viewer.IGwmRebootService { *; }
-keep class com.havalh6.viewer.IGwmRebootService$Stub { *; }
-keep class com.havalh6.viewer.IGwmRebootService$Stub$Proxy { *; }
