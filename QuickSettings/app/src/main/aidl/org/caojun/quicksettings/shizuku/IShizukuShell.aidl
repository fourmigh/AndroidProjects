package org.caojun.quicksettings.shizuku;

interface IShizukuShell {
    /** 给 [packageName] 授予 WRITE_SECURE_SETTINGS，返回命令退出码。 */
    int grantWriteSecureSettings(String packageName);
}
