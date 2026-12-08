# Keep WebView JavaScriptInterface bridge class and annotated methods
-keepattributes *Annotation*
-keepclassmembers class org.eightv.webhid.UsbHidBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class org.eightv.webhid.UsbHidBridge { *; }
