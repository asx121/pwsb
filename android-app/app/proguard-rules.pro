-keep class ** implements com.onesignal.notifications.INotificationServiceExtension {
    <init>();
    void onNotificationReceived(com.onesignal.notifications.INotificationReceivedEvent);
}
-keep class org.pwsb.app.notifications.PwsbNotificationServiceExtension { *; }
-keep class org.pwsb.app.worker.AutoAlertWorker { *; }
