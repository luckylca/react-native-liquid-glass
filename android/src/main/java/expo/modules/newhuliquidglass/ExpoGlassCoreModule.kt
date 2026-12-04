package expo.modules.newhuliquidglass

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.newhu.liquidglass.backdrop.CORNER_RADIUS_CAPSULE
import com.newhu.liquidglass.telemetry.EffectiveScrollFpsProbe
import com.newhu.liquidglass.telemetry.LiquidGlassPerfTelemetry
import com.newhu.liquidglass.telemetry.LiquidGlassTrace
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.kotlin.views.ExpoView

internal class ExpoGlassCoreModule : Module() {
    private val pointerEventHandler = Handler(Looper.getMainLooper())

    private fun setPerformanceTelemetry(enabled: Boolean) {
        val isDebuggable = appContext.currentActivity?.applicationInfo?.let {
            it.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        } ?: false
        // Release builds used to be unable to record any engine counter, which
        // made every in-app Release measurement silently read as zero. The
        // explicit global opt-in keeps shipping builds inert while letting a
        // Release measurement build report the same counters as Debug:
        //   adb shell settings put global newhu_glass_telemetry 1
        val measurementOptIn = run {
            val resolver = appContext.reactContext?.contentResolver
                ?: appContext.currentActivity?.contentResolver
                ?: return@run false
            Settings.Global.getInt(resolver, "newhu_glass_telemetry", 0) == 1
        }
        val shouldEnable = enabled && (isDebuggable || measurementOptIn)
        val resolver = appContext.reactContext?.contentResolver ?: appContext.currentActivity?.contentResolver
        LiquidGlassTrace.setDetailedEnabled(resolver == null ||
            Settings.Global.getInt(resolver, "newhu_glass_detailed_trace", 1) != 0)
        val activity = appContext.currentActivity
        EffectiveScrollInputBridge.setActivityInputObservation(activity, shouldEnable)
        LiquidGlassPerfTelemetry.setEnabled(shouldEnable)
        CoreLiquidGlassRegistry.setScrollTelemetryEnabled(shouldEnable)
        if (shouldEnable) {
            val window = activity?.window
            val refreshRate = window?.decorView?.display?.refreshRate ?: 0f
            LiquidGlassPerfTelemetry.displayRefreshRate(refreshRate)
            window?.decorView?.let { EffectiveScrollFpsProbe.start(it, refreshRate, window) }
        } else {
            EffectiveScrollFpsProbe.stop()
        }
    }

    private fun enableMeasurementOptIn(attempt: Int = 0) {
        val resolver = appContext.reactContext?.contentResolver ?: return
        if (Settings.Global.getInt(resolver, "newhu_glass_telemetry", 0) == 1) {
            val decor = appContext.currentActivity?.window?.decorView
            // Module creation can precede Activity/window attachment on a cold
            // install. Retry the diagnostic opt-in without app-side hooks.
            if (decor?.isAttachedToWindow != true || decor.display == null) {
                if (attempt < 30) pointerEventHandler.postDelayed({ enableMeasurementOptIn(attempt + 1) }, 100)
                return
            }
            setPerformanceTelemetry(true)
        }
    }

    override fun definition() = ModuleDefinition {
        Name("NewHuLiquidGlassCore")

        // Fabric's Expo view ref does not support setNativeProps. This sync JSI
        // entrypoint queues the packet to the UI thread and resolves the actual
        // native consumer by its React tag, avoiding a React commit for every MOVE.
        Function("forwardPointerToSurface") { viewTag: Int, payload: String ->
            if (appContext.reactContext == null) return@Function false
            pointerEventHandler.post {
                appContext.findView<ExpoGlassSurfaceCoreView>(viewTag)?.forwardPointer(payload)
            }
            true
        }

        Function("forwardValueToSurface") { viewTag: Int, payload: String ->
            if (appContext.reactContext == null) return@Function false
            pointerEventHandler.post {
                appContext.findView<ExpoGlassSurfaceCoreView>(viewTag)?.forwardValue(payload)
            }
            true
        }

        // Engine selection, read once per surface at construction.
        //
        // Exposed as a module function rather than a build flag so the *installed*
        // APK can be measured A/B/A against the chain the new engine replaces: same
        // build, same content, same device, same gesture, which is the only way that
        // comparison means anything. See GlassEngineSelection for why both paths
        // exist.
        Function("setEngineSelection") { useV3: Boolean ->
            com.newhu.liquidglass.rendering.GlassEngineSelection.useV3 = useV3
        }
        Function("getEngineSelection") {
            com.newhu.liquidglass.rendering.GlassEngineSelection.useV3
        }

        // Same route as the telemetry opt-in, so an installed release APK can be
        // swept from adb without rebuilding:
        //   adb shell settings put global newhu_glass_engine 0   # legacy
        //   adb shell settings put global newhu_glass_engine 1   # v3
        OnCreate {
            val resolver = appContext.reactContext?.contentResolver ?: return@OnCreate
            val selection = Settings.Global.getInt(resolver, "newhu_glass_engine", 1)
            com.newhu.liquidglass.rendering.GlassEngineSelection.useV3 = selection != 0
            // ADB opt-in observes ordinary consumers without app-side benchmark hooks.
            pointerEventHandler.post { enableMeasurementOptIn() }
        }
        OnActivityEntersForeground {
            pointerEventHandler.post { enableMeasurementOptIn() }
        }

        View(ExpoGlassProviderCoreView::class) {
            Name("GlassCaptureSource")
            Prop("providerId") { view: ExpoGlassProviderCoreView, id: String -> view.providerId = id }
            Prop("underlayProviderId") { view: ExpoGlassProviderCoreView, id: String? -> view.underlayProviderId = id }
            Prop("captureMode") { view: ExpoGlassProviderCoreView, mode: String? -> view.captureMode = mode ?: "live" }
            Prop("captureOnly") { view: ExpoGlassProviderCoreView, value: Boolean? -> view.captureOnly = value ?: false }
            Prop("snapshotBlurRadiusDp") { view: ExpoGlassProviderCoreView, radius: Float? -> view.snapshotBlurRadiusDp = radius ?: 0f }
            Prop("sourceRevision") { view: ExpoGlassProviderCoreView, revision: String? -> view.sourceRevision = revision }
        }

        View(ExpoGlassSurfaceCoreView::class) {
            Name("GlassSurface")
            Prop("renderingEnabled") { view: ExpoGlassSurfaceCoreView, value: Boolean? ->
                view.setRenderingEnabled(value ?: true)
            }
            Prop("providerId") { view: ExpoGlassSurfaceCoreView, id: String -> view.providerId = id }
            Prop("sharedPassOrder") { view: ExpoGlassSurfaceCoreView, value: Int? -> view.sharedPassOrder = value ?: 0 }
            Prop("sharedPassZIndex") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.sharedPassZIndex = kotlin.math.round(value ?: 1f).toInt() }
            Prop("cornerRadius") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setCornerRadius(value) }
            Prop("shapeMaskText") { view: ExpoGlassSurfaceCoreView, value: String? -> view.setShapeMaskText(value) }
            Prop("shapeMaskFontSize") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setShapeMaskFontSize(value) }
            Prop("shapeMaskFontWeight") { view: ExpoGlassSurfaceCoreView, value: Int? -> view.setShapeMaskFontWeight(value) }
            Prop("progressiveBlurIntensity") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setProgressiveBlurIntensity(value) }
            Prop("opticsModel") { view: ExpoGlassSurfaceCoreView, value: String? -> view.setOpticsModel(value) }
            Prop("highlightStyle") { view: ExpoGlassSurfaceCoreView, value: String? -> view.setHighlightStyle(value) }
            Prop("interactionProfile") { view: ExpoGlassSurfaceCoreView, value: String? -> view.setInteractionProfile(value) }
            Prop("contentScaleX") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setContentScaleX(value) }
            Prop("contentScaleY") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setContentScaleY(value) }
            Prop("sampleOffsetX") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSampleOffsetX(value) }
            Prop("sampleOffsetY") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSampleOffsetY(value) }
            Prop("toggleFraction") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setToggleFraction(value) }
            Prop("toggleTrackColorOff") { view: ExpoGlassSurfaceCoreView, value: Int? -> view.setToggleTrackColorOff(value) }
            Prop("toggleTrackColorOn") { view: ExpoGlassSurfaceCoreView, value: Int? -> view.setToggleTrackColorOn(value) }
            Prop("toggleTrackWidth") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setToggleTrackWidth(value) }
            Prop("toggleTrackHeight") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setToggleTrackHeight(value) }
            Prop("toggleSolidBackdropColor") { view: ExpoGlassSurfaceCoreView, value: Int? -> view.setToggleSolidBackdropColor(value) }
            Prop("brightness") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setBrightness(value) }
            Prop("contrast") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setContrast(value) }
            Prop("highlightFalloff") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setHighlightFalloff(value) }
            Prop("highlightColor") { view: ExpoGlassSurfaceCoreView, value: Int? -> view.setHighlightColor(value) }
            Prop("surfaceColor") { view: ExpoGlassSurfaceCoreView, value: Int? -> view.setSurfaceColor(value) }
            Prop("sdfContrast") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSdfContrast(value) }
            Prop("sdfBrightness") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSdfBrightness(value) }
            Prop("sdfSaturation") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSdfSaturation(value) }
            Prop("sdfOuterShadowAlpha") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSdfOuterShadowAlpha(value) }
            Prop("sdfOuterShadowBlurRadius") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSdfOuterShadowBlurRadius(value) }
            Prop("sdfOuterShadowOffsetY") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSdfOuterShadowOffsetY(value) }
            Prop("sdfInnerShadowAlpha") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSdfInnerShadowAlpha(value) }
            Prop("sdfInnerShadowExtent") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSdfInnerShadowExtent(value) }
            Prop("blurRadius") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setBlurRadius(value) }
            Prop("refractionHeight") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setRefractionHeight(value) }
            Prop("refractionAmount") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setRefractionAmount(value) }
            Prop("depthEffect") { view: ExpoGlassSurfaceCoreView, value: Boolean? -> view.setDepthEffect(value) }
            Prop("bodyRefractionAmount") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setBodyRefractionAmount(value) }
            Prop("interactionPointX") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setInteractionPointX(value) }
            Prop("interactionPointY") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setInteractionPointY(value) }
            Prop("interactionProgress") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setInteractionProgress(value) }
            Prop("pointerEvent") { view: ExpoGlassSurfaceCoreView, value: String? -> view.forwardPointerProp(value) }
            Prop("valueEvent") { view: ExpoGlassSurfaceCoreView, value: String? -> view.forwardValueProp(value) }
            Prop("interactionVelocityX") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setInteractionVelocityX(value) }
            Prop("interactionVelocityY") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setInteractionVelocityY(value) }
            Prop("saturation") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSaturation(value) }
            Prop("tint") { view: ExpoGlassSurfaceCoreView, value: Int? -> view.setTint(value) }
            Prop("tintAlpha") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setTintAlpha(value) }
            Prop("chromaticAberration") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setChromaticAberration(value) }
            Prop("noiseAlpha") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setNoiseAlpha(value) }
            Prop("highlightAlpha") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setHighlightAlpha(value) }
            Prop("specularStrength") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setSpecularStrength(value) }
            Prop("fresnelStrength") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setFresnelStrength(value) }
            Prop("innerShadowStrength") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setInnerShadowStrength(value) }
            Prop("shadowOpacity") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setShadowOpacity(value) }
            Prop("shadowRadius") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setShadowRadius(value) }
            Prop("shadowOffsetY") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setShadowOffsetY(value) }
            Prop("highlightWidth") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setHighlightWidth(value) }
            Prop("lightAngle") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setLightAngle(value) }
            Prop("interactive") { view: ExpoGlassSurfaceCoreView, value: Boolean? -> view.setInteractive(value) }
            Prop("motionX") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setMotionX(value) }
            Prop("motionY") { view: ExpoGlassSurfaceCoreView, value: Float? -> view.setMotionY(value) }
            Prop("displacementOnlyDebug") { view: ExpoGlassSurfaceCoreView, value: Boolean? -> view.setDisplacementOnlyDebug(value) }
            Prop("sdfDisplacementMapDebug") { view: ExpoGlassSurfaceCoreView, value: Boolean? -> view.setSdfDisplacementMapDebug(value) }
            Prop("continuous") { view: ExpoGlassSurfaceCoreView, value: Boolean? -> view.setContinuous(value) }
            Prop("sharedSource") { view: ExpoGlassSurfaceCoreView, value: Boolean? -> view.setSharedSource(value) }
            Prop("captureProbe") { view: ExpoGlassSurfaceCoreView, value: Boolean? -> view.setCaptureProbe(value) }
            Prop("syncContentTransform") { view: ExpoGlassSurfaceCoreView, value: Boolean? -> view.syncContentTransform = value ?: false }
        }

        Function("setPerformanceTelemetryEnabled") { enabled: Boolean ->
            pointerEventHandler.post { setPerformanceTelemetry(enabled) }
        }
        Function("beginEffectiveScrollFpsSession") { page: String ->
            EffectiveScrollFpsProbe.beginSession(page)
        }
        AsyncFunction("getPerformanceStats") {
            LiquidGlassPerfTelemetry.snapshot() + EffectiveScrollFpsProbe.snapshot()
        }
        Function("setSharedPassEnabled") { enabled: Boolean ->
            com.newhu.liquidglass.core.SharedGlassPass.setEnabled(enabled)
        }
        Function("setSharedPassProbe") { enabled: Boolean ->
            com.newhu.liquidglass.core.SharedGlassPass.PROBE = enabled
        }
        Function("setCaptureMode") { providerId: String, mode: String ->
            CoreLiquidGlassRegistry.setCaptureMode(providerId, mode)
        }
        Function("prepareFrozenBackdrop") { providerId: String, blurRadiusDp: Float ->
            CoreLiquidGlassRegistry.prepareFrozenBackdrop(providerId, blurRadiusDp)
        }
    }
}
