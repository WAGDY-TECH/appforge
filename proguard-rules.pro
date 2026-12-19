# AppForge R8 rules. Serialization/Hilt/Room keep rules ship with their
# libraries (consumer rules); only app-specific reflection-free code here.
-keep class com.appforge.spec.** { *; }
-keep class com.appforge.data.remote.** { *; }
-dontwarn org.jetbrains.annotations.**
