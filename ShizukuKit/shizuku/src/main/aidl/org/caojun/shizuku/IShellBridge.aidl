package org.caojun.shizuku;

/**
 * 自研 shell 桥接服务。
 * 由 app_process 以 shell (UID 2000) 身份启动，向宿主暴露一个最小接口：
 * 只负责按类名创建调用方的 UserService，并把它的 IBinder 返回给宿主。
 */
interface IShellBridge {

    /** 服务端进程自己的 Linux UID，正常情况下应为 2000 (shell)。 */
    int getServerUid();

    /** 服务端进程的 SELinux 上下文，便于排查。 */
    String getSeContext();

    /**
     * 实例化宿主 APK 里名为 [className] 的 UserService，返回其 IBinder。
     * 同类名的实例会被复用；返回 null 表示加载失败。
     */
    IBinder bindUserService(String className, int version);

    /** 让服务端进程退出。 */
    void exit();
}
