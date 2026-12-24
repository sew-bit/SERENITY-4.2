# Detox Lock keeps no reflection based code, the defaults of AGP are enough.
# Keep the accessibility service and the admin receiver (they are referenced
# from the manifest only, but R8 must not strip their entry points).
-keep class com.detox.lock.BlockerService { *; }
-keep class com.detox.lock.AdminReceiver { *; }
-keep class com.detox.lock.BootReceiver { *; }
