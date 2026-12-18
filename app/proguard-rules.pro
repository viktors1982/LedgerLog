# Keep Room entities, POJO query projections, and database classes
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep class com.ledgerlog.finance.data.local.** { *; }
-dontwarn androidx.room.paging.**

# Keep enum names/values used by Room TypeConverters and DataStore Preferences
-keepclassmembers enum com.ledgerlog.finance.data.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep DataStore preferences
-keep class androidx.datastore.preferences.** { *; }

# Keep Jetpack Glance widgets and ActionCallback subclasses across app updates
-keep class * extends androidx.glance.appwidget.GlanceAppWidget {
    public <init>();
}
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver
-keep class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}

# Keep WorkManager CoroutineWorker subclasses instantiated via reflection
-keep class com.ledgerlog.finance.service.WidgetRefreshWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep opt-in BankNotificationListenerService instantiated by Android OS
-keep class com.ledgerlog.finance.service.BankNotificationListenerService { *; }

# Keep AndroidX Biometric prompt internals
-keep class androidx.biometric.** { *; }
-dontwarn androidx.biometric.**
