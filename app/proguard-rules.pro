-optimizationpasses 5
-dontusemixedcaseclassnames
-dontskipnonpubliclibraryclasses
-verbose
-repackageclasses 'o'
-allowaccessmodification
-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
}
-keep class com.autostreak.app.StreakAccessibilityService { *; }
-keep class com.autostreak.app.AlarmReceiver { *; }
-keep class com.autostreak.app.UnlockReceiver { *; }
-keep class com.autostreak.app.ReminderReceiver { *; }
-keep class com.autostreak.app.ReminderActionReceiver { *; }
