

-keep class com.gpsbt.transfer.MainActivity { *; }
-keep class com.gpsbt.transfer.App { *; }
-keep class com.gpsbt.transfer.service.GpsOutputService { *; }
-keep class com.gpsbt.transfer.service.ReceiveService { *; }
-keep class com.gpsbt.transfer.boot.BootReceiver { *; }
-keep class com.gpsbt.transfer.boot.ServiceWatchdog { *; }

-keep class com.gpsbt.transfer.ui.view.PulseButtonView { *; }
-keep class com.gpsbt.transfer.ui.view.SatelliteRadarView { *; }
-keep class com.gpsbt.transfer.ui.view.StatCardView { *; }

-keep public class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}


-keepclassmembers enum * { *; }


-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes *Annotation*


-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
