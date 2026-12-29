package com.leaf.hyperdragshare.codex

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.util.concurrent.atomic.AtomicBoolean

/** The portal may supplement the scanner. It never starts or ends a drag. */
internal object PortalHooks {
    private const val TAG = "DragShare/Taplus"
    private const val SERVICE_CLASS =
        "com.miui.contentextension.services.TextContentExtensionService"
    private const val BASE_FLOAT_CLASS =
        "com.miui.contentextension.text.floatview.BaseFloatView"

    @SuppressLint("StaticFieldLeak") // Only the portal Application is retained.
    @Volatile
    private var portalApplication: Context? = null
    private val reporting = AtomicBoolean()

    fun install(module: XposedInterface, classLoader: ClassLoader) {
        try {
            val addCard = PortalReflect.requireMethod(
                PortalReflect.requireClass(BASE_FLOAT_CLASS, classLoader), "addToWindow",
            )
            module.hook(addCard).intercept(Hooker { chain ->
                val claimed = try {
                    host(chain.thisObject)?.let(PortalCardGuard::shouldSkip) == true
                } catch (_: Throwable) {
                    // The module provider may be unavailable, disabled or from an older build.
                    false
                }
                if (claimed) null else chain.proceed()
            })
        } catch (error: Throwable) {
            DragShareLog.w(TAG, "unable to install duplicate card hook", error)
        }

        // Both onPickText and onPickImage call this gate after Taplus's own policy checks.
        // Read the invocation argument only on success. Never consult the last static bitmap.
        try {
            val accepted = PortalReflect.requireMethod(
                PortalReflect.requireClass(SERVICE_CLASS, classLoader), "initPresentationType",
                PortalReflect.requireClass("miui.contentcatcher.sdk.ClientCatcherResult", classLoader),
            )
            module.hook(accepted).intercept(Hooker { chain ->
                val observed = android.os.SystemClock.uptimeMillis()
                val result = chain.proceed()
                if (result == true) {
                    try {
                        val app = host(chain.thisObject)
                        val pick = chain.args.firstOrNull()
                        if (app != null && pick != null) PortalContentCaptureSource.accepted(app, pick, observed)
                    } catch (_: Throwable) {
                        // A changed ROM format must never interfere with the host's own decision.
                    }
                }
                result
            })
        } catch (error: Throwable) {
            DragShareLog.w(TAG, "portal image callback unavailable", error)
        }

        try {
            val onImage = PortalReflect.requireMethod(
                PortalReflect.requireClass(SERVICE_CLASS, classLoader), "onPickImage",
                PortalReflect.requireClass("miui.contentcatcher.sdk.ClientCatcherResult", classLoader),
            )
            val load = PortalReflect.requireMethod(
                PortalReflect.requireClass("com.miui.contentextension.utils.IconManager", classLoader),
                "loadImageSync", Context::class.java, String::class.java,
            )
            module.hook(onImage).intercept(Hooker { chain ->
                val pick = chain.args.firstOrNull()
                if (pick == null) chain.proceed()
                else PortalContentCaptureSource.duringImage(
                    host(chain.thisObject), pick, android.os.SystemClock.uptimeMillis(),
                ) { chain.proceed() }
            })
            module.hook(load).intercept(Hooker { chain ->
                val result = chain.proceed()
                PortalContentCaptureSource.loaded(chain.args.getOrNull(1) as? String, result as? android.graphics.Bitmap)
                result
            })
        } catch (error: Throwable) {
            DragShareLog.w(TAG, "portal web image callback unavailable", error)
        }

        // The activity process need not create the text service. A late injection can instead
        // attach when the service starts.
        try {
            val create = PortalReflect.requireMethod(
                PortalReflect.requireClass("android.app.Instrumentation", classLoader),
                "callApplicationOnCreate",
                Application::class.java,
            )
            module.hook(create).intercept(Hooker { chain ->
                val result = chain.proceed()
                attach(chain.args.firstOrNull() as? Application)
                result
            })
        } catch (error: Throwable) {
            DragShareLog.w(TAG, "unable to install application hook", error)
        }
        try {
            val create = PortalReflect.requireMethod(
                PortalReflect.requireClass(SERVICE_CLASS, classLoader), "onCreate",
            )
            module.hook(create).intercept(Hooker { chain ->
                val result = chain.proceed()
                attach(chain.thisObject as? Context)
                result
            })
        } catch (error: Throwable) {
            DragShareLog.w(TAG, "unable to install service fallback", error)
        }
    }

    // A warm host can miss both lifecycle callbacks. Use only this service or card instance.
    private fun host(receiver: Any?): Context? {
        portalApplication?.let { return it }
        if (receiver == null) return null
        val context = receiver as? Context ?: runCatching {
            PortalReflect.getObjectField(receiver, "mContext") as? Context
        }.getOrNull()
        attach(context)
        return portalApplication
    }

    @Synchronized
    private fun attach(context: Context?) {
        if (portalApplication != null || context == null) return
        try {
            val app = context.applicationContext ?: (context as? Application) ?: return
            if (app.packageName != PORTAL_PACKAGE) return
            portalApplication = app
            report(app)
            // Re-checks report only version and pid. This observer must outlive the text service.
            if (Application.getProcessName() == PORTAL_PACKAGE) {
                val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) = report(app)
                }
                app.contentResolver.registerContentObserver(DragShareSettings.settingsUri(), false, observer)
            }
        } catch (error: Throwable) {
            DragShareLog.w(TAG, "unable to attach portal application", error)
        }
    }

    private fun report(app: Context) {
        if (!reporting.compareAndSet(false, true)) return
        Thread({
            try {
                ModuleActivation.reportInjected(app)
            } finally {
                reporting.set(false)
            }
        }, "DragShare-PortalActivation").start()
    }
}
