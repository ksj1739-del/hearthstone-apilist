# 직렬화 모델과 WorkManager Worker 는 R8 이 지우면 런타임에 터진다.
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisible*Annotations
-keepclasseswithmembers class ** {
    @kotlinx.serialization.Serializable <fields>;
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    static **$* *;
}
-keep class com.hsbg.tracker.data.** { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-dontnote kotlinx.serialization.**
-dontwarn kotlinx.serialization.**
-dontwarn org.slf4j.**
-dontwarn okhttp3.**
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
