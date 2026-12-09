# Shizuku 通过类名加载 UserService，需避免 R8 重命名
-keep class org.caojun.quicksettings.shizuku.ShizukuShellService { *; }
-keep class org.caojun.quicksettings.shizuku.IShizukuShell$Stub { *; }
-keep interface org.caojun.quicksettings.shizuku.IShizukuShell { *; }
