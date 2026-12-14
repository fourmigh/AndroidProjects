# 自研 shell 桥：服务端由 app_process 反射启动，必须保留。
-keep class org.caojun.shizuku.server.ShellBridgeServer { *; }
-keep class org.caojun.shizuku.server.ShellBridgeService { *; }
-keep class org.caojun.shizuku.IShellBridge$Stub { *; }
-keep interface org.caojun.shizuku.IShellBridge { *; }
-keep class org.caojun.shizuku.ShellBridgeProvider { *; }
