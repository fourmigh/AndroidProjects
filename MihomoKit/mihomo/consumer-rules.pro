# gomobile 生成的 Java 绑定与 Go 运行时通过 JNI 反射访问，需保留
-keep class org.caojun.mihomokit.core.** { *; }
-keep class go.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
