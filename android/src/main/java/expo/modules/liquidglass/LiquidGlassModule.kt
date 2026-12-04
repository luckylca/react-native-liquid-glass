package expo.modules.liquidglass

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.github.luckylca.liquidglass.backdrop.CORNER_RADIUS_CAPSULE
import io.github.luckylca.liquidglass.telemetry.EffectiveScrollFpsProbe
import io.github.luckylca.liquidglass.telemetry.LiquidGlassPerfTelemetry
import io.github.luckylca.liquidglass.telemetry.LiquidGlassTrace
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.kotlin.views.ExpoView

internal class LiquidGlassModule : Module() {
    private val pointerEventHandler = Handler(Looper.getMainLooper())

    private fun setPerformanceTelemetry(enabled: Boolean) {
        val isDebuggable = appContext.currentActivity?.applicationInfo?.let {
            it.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        } ?: false
        // Release builds used to be unable to record any engine counter, which
        // made every in-app Release measurement silently read as zero. The
        // explicit global opt-in keeps shipping builds inert while letting a
        // Release measurement build report the same counters as Debug:
        //   adb shell settings put global liquid_glass_telemetry 1
        val measurementOptIn = run {
            val resolver = appContext.reactContext?.contentResolver
                ?: appContext.currentActivity?.contentResolver
                ?: return@run false
            Settings.Global.getInt(resolver, "liquid_glass_telemetry", 0) == 1
        }
        val shouldEnable = enabled && (isDebuggable || measurementOptIn)
        val resolver = appContext.reactContext?.contentResolver ?: appContext.currentActivity?.contentResolver
        LiquidGlassTrace.setDetailedEnabled(resolver == null ||
            Settings.Global.getInt(resolver, "liquid_glass_detailed_trace", 1) != 0)
        val activity = appContext.currentActivity
        EffectiveScrollInputBridge.setActivityInputObservation(activity, shouldEnable)
        LiquidGlassPerfTelemetry.setEnabled(shouldEnable)
        GlassRegistry.setScrollTelemetryEnabled(shouldEnable)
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
        if (Settings.Global.getInt(resolver, "liquid_glass_telemetry", 0) == 1) {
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
        Name("LiquidGlass")
        localMaterialDefinition(appContext)

        // Fabric's Expo view ref does not support setNativeProps. This sync JSI
        // entrypoint queues the packet to the UI thread and resolves the actual
        // native consumer by its React tag, avoiding a React commit for every MOVE.
        Function("forwardPointerToSurface") { viewTag: Int, payload: String ->
            if (appContext.reactContext == null) return@Function false
            pointerEventHandler.post {
                appContext.findView<GlassSurfaceView>(viewTag)?.forwardPointer(payload)
            }
            true
        }

        Function("forwardValueToSurface") { viewTag: Int, payload: String ->
            if (appContext.reactContext == null) return@Function false
            pointerEventHandler.post {
                appContext.findView<GlassSurfaceView>(viewTag)?.forwardValue(payload)
            }
            true
        }

        OnCreate {
            pointerEventHandler.post { enableMeasurementOptIn() }
        }
        OnActivityEntersForeground {
            pointerEventHandler.post { enableMeasurementOptIn() }
        }

        View(GlassCaptureView::class) {
            Name("GlassCaptureSource")
            Prop("providerId") { view: GlassCaptureView, id: String -> view.providerId = id }
            Prop("underlayProviderId") { view: GlassCaptureView, id: String? -> view.underlayProviderId = id }
            Prop("captureMode") { view: GlassCaptureView, mode: String? -> view.captureMode = mode ?: "live" }
            Prop("captureOnly") { view: GlassCaptureView, value: Boolean? -> view.captureOnly = value ?: false }
            Prop("snapshotBlurRadiusDp") { view: GlassCaptureView, radius: Float? -> view.snapshotBlurRadiusDp = radius ?: 0f }
            Prop("sourceRevision") { view: GlassCaptureView, revision: String? -> view.sourceRevision = revision }
        }

        View(GlassSurfaceView::class) {
            Name("GlassSurface")
            Prop("renderingEnabled") { view: GlassSurfaceView, value: Boolean? ->
                view.setRenderingEnabled(value ?: true)
            }
            Prop("providerId") { view: GlassSurfaceView, id: String -> view.providerId = id }
            Prop("sharedPassOrder") { view: GlassSurfaceView, value: Int? -> view.sharedPassOrder = value ?: 0 }
            Prop("sharedPassZIndex") { view: GlassSurfaceView, value: Float? -> view.sharedPassZIndex = kotlin.math.round(value ?: 1f).toInt() }
            Prop("cornerRadius") { view: GlassSurfaceView, value: Float? -> view.setCornerRadius(value) }
            Prop("shapeMaskText") { view: GlassSurfaceView, value: String? -> view.setShapeMaskText(value) }
            Prop("shapeMaskFontSize") { view: GlassSurfaceView, value: Float? -> view.setShapeMaskFontSize(value) }
            Prop("shapeMaskFontWeight") { view: GlassSurfaceView, value: Int? -> view.setShapeMaskFontWeight(value) }
            Prop("progressiveBlurIntensity") { view: GlassSurfaceView, value: Float? -> view.setProgressiveBlurIntensity(value) }
            Prop("opticsModel") { view: GlassSurfaceView, value: String? -> view.setOpticsModel(value) }
            Prop("highlightStyle") { view: GlassSurfaceView, value: String? -> view.setHighlightStyle(value) }
            Prop("interactionProfile") { view: GlassSurfaceView, value: String? -> view.setInteractionProfile(value) }
            Prop("contentScaleX") { view: GlassSurfaceView, value: Float? -> view.setContentScaleX(value) }
            Prop("contentScaleY") { view: GlassSurfaceView, value: Float? -> view.setContentScaleY(value) }
            Prop("sampleOffsetX") { view: GlassSurfaceView, value: Float? -> view.setSampleOffsetX(value) }
            Prop("sampleOffsetY") { view: GlassSurfaceView, value: Float? -> view.setSampleOffsetY(value) }
            Prop("toggleFraction") { view: GlassSurfaceView, value: Float? -> view.setToggleFraction(value) }
            Prop("toggleTrackColorOff") { view: GlassSurfaceView, value: Int? -> view.setToggleTrackColorOff(value) }
            Prop("toggleTrackColorOn") { view: GlassSurfaceView, value: Int? -> view.setToggleTrackColorOn(value) }
            Prop("toggleTrackWidth") { view: GlassSurfaceView, value: Float? -> view.setToggleTrackWidth(value) }
            Prop("toggleTrackHeight") { view: GlassSurfaceView, value: Float? -> view.setToggleTrackHeight(value) }
            Prop("toggleSolidBackdropColor") { view: GlassSurfaceView, value: Int? -> view.setToggleSolidBackdropColor(value) }
            Prop("brightness") { view: GlassSurfaceView, value: Float? -> view.setBrightness(value) }
            Prop("contrast") { view: GlassSurfaceView, value: Float? -> view.setContrast(value) }
            Prop("highlightFalloff") { view: GlassSurfaceView, value: Float? -> view.setHighlightFalloff(value) }
            Prop("highlightColor") { view: GlassSurfaceView, value: Int? -> view.setHighlightColor(value) }
            Prop("surfaceColor") { view: GlassSurfaceView, value: Int? -> view.setSurfaceColor(value) }
            Prop("sdfContrast") { view: GlassSurfaceView, value: Float? -> view.setSdfContrast(value) }
            Prop("sdfBrightness") { view: GlassSurfaceView, value: Float? -> view.setSdfBrightness(value) }
            Prop("sdfSaturation") { view: GlassSurfaceView, value: Float? -> view.setSdfSaturation(value) }
            Prop("sdfOuterShadowAlpha") { view: GlassSurfaceView, value: Float? -> view.setSdfOuterShadowAlpha(value) }
            Prop("sdfOuterShadowBlurRadius") { view: GlassSurfaceView, value: Float? -> view.setSdfOuterShadowBlurRadius(value) }
            Prop("sdfOuterShadowOffsetY") { view: GlassSurfaceView, value: Float? -> view.setSdfOuterShadowOffsetY(value) }
            Prop("sdfInnerShadowAlpha") { view: GlassSurfaceView, value: Float? -> view.setSdfInnerShadowAlpha(value) }
            Prop("sdfInnerShadowExtent") { view: GlassSurfaceView, value: Float? -> view.setSdfInnerShadowExtent(value) }
            Prop("blurRadius") { view: GlassSurfaceView, value: Float? -> view.setBlurRadius(value) }
            Prop("refractionHeight") { view: GlassSurfaceView, value: Float? -> view.setRefractionHeight(value) }
            Prop("refractionAmount") { view: GlassSurfaceView, value: Float? -> view.setRefractionAmount(value) }
            Prop("depthEffect") { view: GlassSurfaceView, value: Boolean? -> view.setDepthEffect(value) }
            Prop("bodyRefractionAmount") { view: GlassSurfaceView, value: Float? -> view.setBodyRefractionAmount(value) }
            Prop("interactionPointX") { view: GlassSurfaceView, value: Float? -> view.setInteractionPointX(value) }
            Prop("interactionPointY") { view: GlassSurfaceView, value: Float? -> view.setInteractionPointY(value) }
            Prop("interactionProgress") { view: GlassSurfaceView, value: Float? -> view.setInteractionProgress(value) }
            Prop("pointerEvent") { view: GlassSurfaceView, value: String? -> view.forwardPointerProp(value) }
            Prop("valueEvent") { view: GlassSurfaceView, value: String? -> view.forwardValueProp(value) }
            Prop("interactionVelocityX") { view: GlassSurfaceView, value: Float? -> view.setInteractionVelocityX(value) }
            Prop("interactionVelocityY") { view: GlassSurfaceView, value: Float? -> view.setInteractionVelocityY(value) }
            Prop("saturation") { view: GlassSurfaceView, value: Float? -> view.setSaturation(value) }
            Prop("tint") { view: GlassSurfaceView, value: Int? -> view.setTint(value) }
            Prop("tintAlpha") { view: GlassSurfaceView, value: Float? -> view.setTintAlpha(value) }
            Prop("chromaticAberration") { view: GlassSurfaceView, value: Float? -> view.setChromaticAberration(value) }
            Prop("noiseAlpha") { view: GlassSurfaceView, value: Float? -> view.setNoiseAlpha(value) }
            Prop("highlightAlpha") { view: GlassSurfaceView, value: Float? -> view.setHighlightAlpha(value) }
            Prop("specularStrength") { view: GlassSurfaceView, value: Float? -> view.setSpecularStrength(value) }
            Prop("fresnelStrength") { view: GlassSurfaceView, value: Float? -> view.setFresnelStrength(value) }
            Prop("innerShadowStrength") { view: GlassSurfaceView, value: Float? -> view.setInnerShadowStrength(value) }
            Prop("shadowOpacity") { view: GlassSurfaceView, value: Float? -> view.setShadowOpacity(value) }
            Prop("shadowRadius") { view: GlassSurfaceView, value: Float? -> view.setShadowRadius(value) }
            Prop("shadowOffsetY") { view: GlassSurfaceView, value: Float? -> view.setShadowOffsetY(value) }
            Prop("highlightWidth") { view: GlassSurfaceView, value: Float? -> view.setHighlightWidth(value) }
            Prop("lightAngle") { view: GlassSurfaceView, value: Float? -> view.setLightAngle(value) }
            Prop("interactive") { view: GlassSurfaceView, value: Boolean? -> view.setInteractive(value) }
            Prop("motionX") { view: GlassSurfaceView, value: Float? -> view.setMotionX(value) }
            Prop("motionY") { view: GlassSurfaceView, value: Float? -> view.setMotionY(value) }
            Prop("displacementOnlyDebug") { view: GlassSurfaceView, value: Boolean? -> view.setDisplacementOnlyDebug(value) }
            Prop("sdfDisplacementMapDebug") { view: GlassSurfaceView, value: Boolean? -> view.setSdfDisplacementMapDebug(value) }
            Prop("continuous") { view: GlassSurfaceView, value: Boolean? -> view.setContinuous(value) }
            Prop("sharedSource") { view: GlassSurfaceView, value: Boolean? -> view.setSharedSource(value) }
            Prop("captureProbe") { view: GlassSurfaceView, value: Boolean? -> view.setCaptureProbe(value) }
            Prop("syncContentTransform") { view: GlassSurfaceView, value: Boolean? -> view.syncContentTransform = value ?: false }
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
            io.github.luckylca.liquidglass.core.SharedGlassPass.setEnabled(enabled)
        }
        Function("setSharedPassProbe") { enabled: Boolean ->
            io.github.luckylca.liquidglass.core.SharedGlassPass.PROBE = enabled
        }
        Function("setCaptureMode") { providerId: String, mode: String ->
            GlassRegistry.setCaptureMode(providerId, mode)
        }
        Function("prepareFrozenBackdrop") { providerId: String, blurRadiusDp: Float ->
            GlassRegistry.prepareFrozenBackdrop(providerId, blurRadiusDp)
        }
    }
}
