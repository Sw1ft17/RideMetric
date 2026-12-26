# Keep stack traces readable in the logs.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# Crew Up: Supabase and Ktor find some classes at run time.
-keep class io.github.jan.supabase.** { *; }
-keep class io.ktor.client.engine.** { *; }
-dontwarn io.ktor.**
-dontwarn java.lang.management.**
-dontwarn org.slf4j.**
