-dontusemixedcaseclassnames
-repackageclasses 'o'
-allowaccessmodification
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**

-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
}

-keep class com.autostreak.app.AutoStreakApplication { *; }
-keep class com.autostreak.app.MainActivity { *; }
-keep class com.autostreak.app.AdManager { *; }
-keep class com.autostreak.app.AdManager$* { *; }
-keep class com.autostreak.app.StreakAccessibilityService { *; }
-keep class com.autostreak.app.StreakAccessibilityService$* { *; }
-keep class com.autostreak.app.AlarmReceiver { *; }
-keep class com.autostreak.app.AlarmReceiver$* { *; }
-keep class com.autostreak.app.UnlockReceiver { *; }
-keep class com.autostreak.app.ReminderReceiver { *; }
-keep class com.autostreak.app.ReminderReceiver$* { *; }
-keep class com.autostreak.app.ReminderActionReceiver { *; }
-keep class com.autostreak.app.ReminderActionReceiver$* { *; }

-keep public class com.google.android.gms.ads.** {
    public *;
}
-keep public class com.google.ads.** {
    public *;
}