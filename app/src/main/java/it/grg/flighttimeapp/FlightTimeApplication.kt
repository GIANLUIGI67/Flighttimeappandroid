package it.grg.flighttimeapp

import android.app.Activity
import android.app.Application
import android.content.res.Resources
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import android.util.Log
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.database.FirebaseDatabase
import it.grg.flighttimeapp.aletheia.AletheiaRepository
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class FlightTimeApplication : Application() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        AppLanguageFallback.apply()
        installAppCheckProvider()
        scheduleStartupDiagnostics()
        if (BuildConfig.ALETHEIA_ENABLED) {
            AletheiaMusicRemoteSync.refreshInBackground(this)
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                object : DefaultLifecycleObserver {
                    override fun onStart(owner: LifecycleOwner) {
                        // Flush Aletheia outbox when the app returns to the foreground,
                        // not only while the chat screen is open.
                        appScope.launch {
                            runCatching {
                                AletheiaRepository.create(this@FlightTimeApplication).flushOutbox()
                            }.onFailure {
                                Log.w("FlightTimeApp", "Aletheia outbox flush on foreground failed: ${it.message}")
                            }
                        }
                    }
                }
            )
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                val root = activity.findViewById<View>(android.R.id.content) ?: return
                ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
                    val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                    val base = (v.getTag(R.id.insets_padding_tag) as? InsetsPadding)
                        ?: InsetsPadding(v.paddingLeft, v.paddingTop, v.paddingRight, v.paddingBottom).also {
                            v.setTag(R.id.insets_padding_tag, it)
                        }
                    v.setPadding(base.left, base.top + sys.top, base.right, base.bottom)
                    insets
                }
                ViewCompat.requestApplyInsets(root)
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    private data class InsetsPadding(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private fun scheduleStartupDiagnostics() {
        mainHandler.postDelayed({
            logFirebaseDbUrl()
            probeAppCheckToken()
        }, 1_500L)
    }

    private fun logFirebaseDbUrl() {
        try {
            val url = FirebaseDatabase.getInstance().reference.toString()
            Log.d("FlightTimeApp", "Firebase Realtime DB URL: $url")
        } catch (e: Exception) {
            Log.e("FlightTimeApp", "Failed to read Firebase DB URL: ${e.message}")
        }
    }

    private fun installAppCheckProvider() {
        try {
            val factory = if (isDebuggable()) {
                debugAppCheckProviderFactory() ?: PlayIntegrityAppCheckProviderFactory.getInstance()
            } else {
                PlayIntegrityAppCheckProviderFactory.getInstance()
            }
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(factory)
            Log.d("FlightTimeApp", "App Check provider installed: ${factory.javaClass.simpleName}")
        } catch (e: Exception) {
            Log.w("FlightTimeApp", "App Check provider not installed: ${e.message}")
        }
    }

    private fun probeAppCheckToken() {
        try {
            FirebaseAppCheck.getInstance().getToken(false)
                .addOnSuccessListener {
                    Log.d("FlightTimeApp", "App Check active: token acquired")
                }
                .addOnFailureListener { e ->
                    Log.w("FlightTimeApp", "App Check token not yet available: ${e.message}")
                }
        } catch (e: Exception) {
            Log.w("FlightTimeApp", "App Check token probe failed: ${e.message}")
        }
    }

    private fun isDebuggable(): Boolean {
        return (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    private fun debugAppCheckProviderFactory(): AppCheckProviderFactory? {
        return try {
            val factoryClass = Class.forName("com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory")
            val getInstance = factoryClass.getMethod("getInstance")
            getInstance.invoke(null) as AppCheckProviderFactory
        } catch (e: Exception) {
            Log.w("FlightTimeApp", "Debug App Check provider unavailable: ${e.message}")
            null
        }
    }
}

private object AppLanguageFallback {
    private val supportedLanguages = setOf("en", "fr", "it", "ar", "es", "zh", "de", "ja", "cs")

    fun apply() {
        val primaryLocale = Resources.getSystem().configuration.locales.get(0)
        val languageTag = resolvedLanguageTag(primaryLocale)
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(languageTag))
    }

    private fun resolvedLanguageTag(locale: Locale): String {
        val language = locale.language.lowercase(Locale.US)
        return if (supportedLanguages.contains(language)) language else "en"
    }
}
