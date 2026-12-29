package com.itbutik.passvault

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.itbutik.passvault.core.Crypto
import com.itbutik.passvault.core.Field
import com.itbutik.passvault.core.FieldKind
import com.itbutik.passvault.core.ItemContent
import com.itbutik.passvault.core.ItemTypes
import com.itbutik.passvault.core.KdfParams
import com.itbutik.passvault.device.AndroidFiles
import com.itbutik.passvault.device.AndroidFingerprint
import com.itbutik.passvault.device.DocumentFile
import com.itbutik.passvault.device.looksRooted
import com.itbutik.passvault.ui.AppScreens
import com.itbutik.passvault.ui.TestTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : FragmentActivity() {
    private val app get() = application as PassVaultApp
    private val model: AppModel by viewModels {
        viewModelFactory { initializer { AppModel(app.vault, app.items, app.types, app.backups, Dispatchers.Default, app.clipboard::copy, app::eraseEverything, looksRooted()).apply { start(app::load, app.locked) } } }
    }

    private val files by lazy { AndroidFiles(newFile, oldFile) }
    private val newFile = registerForActivityResult(ActivityResultContracts.CreateDocument(AndroidFiles.TYPE)) { model.savePicked(it?.let { uri -> DocumentFile(contentResolver, uri) }) }
    private val oldFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { model.openPicked(it?.let { uri -> DocumentFile(contentResolver, uri) }) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        blockScreenshots()
        // S20: ignore taps while another app covers the screen, and hide such windows where Android allows it.
        window.decorView.filterTouchesWhenObscured = true
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        // Only real accessibility tools, such as TalkBack, may read the screen. Android 14 and later enforce this.
        if (Build.VERSION.SDK_INT >= 34) window.decorView.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        model.fingerprint = AndroidFingerprint(this)
        model.files = files
        setContent {
            val ui by model.ui.collectAsState()
            BackHandler(enabled = ui.sheet != null || ui.busy || ui.screen.back != null) { model.back() }
            AppScreens(ui, model, { model.lockNow(app::lock) }, if (BuildConfig.TEST_TOOLS) testTools else null)
        }
    }

    override fun onResume() { super.onResume(); app.clipboard.clearIfDue(); model.onResume() }
    override fun onPause() { model.onPause(); super.onPause() }
    override fun onStop() { if (!isChangingConfigurations) model.onLeave(); super.onStop() }
    override fun onUserInteraction() { super.onUserInteraction(); model.touched() }
    override fun onDestroy() { model.fingerprint = null; model.files = null; super.onDestroy() }

    /** S18. Only test builds can turn this off, from their hidden test tools. */
    private fun blockScreenshots() {
        val allowed = BuildConfig.TEST_TOOLS && testTools.screenshotsAllowed
        if (allowed) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    }

    private val testTools = object : TestTools {
        private val prefs by lazy { getSharedPreferences("test-tools", Context.MODE_PRIVATE) }
        override var screenshotsAllowed: Boolean
            get() = prefs.getBoolean("screenshots", false)
            set(value) { prefs.edit().putBoolean("screenshots", value).apply(); blockScreenshots() }

        override fun measureUnlock(done: (Long) -> Unit) {
            lifecycleScope.launch {
                done(withContext(Dispatchers.Default) {
                    val t = System.nanoTime()
                    Crypto.deriveKey("speed test only".toCharArray(), Crypto.randomBytes(16), KdfParams.DEFAULT).wipe()
                    (System.nanoTime() - t) / 1_000_000
                })
            }
        }

        override fun addItems(done: (Int) -> Unit) {
            lifecycleScope.launch {
                done(withContext(Dispatchers.Default) {
                    val types = ItemTypes.BUILT_IN
                    // Stops when the vault locks.
                    (1..1000).takeWhile { n ->
                        val t = types[n % types.size]
                        val fields = t.fields.map { Field(it.name, it.kind, if (it.kind == FieldKind.CHOICE) it.choices.first() else "Sample $n") }
                        runCatching { app.items.save(null, ItemContent("Sample %04d".format(n), t.id, t.name, t.icon, fields)).close() }.isSuccess
                    }.size
                })
            }
        }

        override fun eraseVault() {
            lifecycleScope.launch { withContext(Dispatchers.Default) { app.eraseEverything() }; model.go(Screen.WELCOME) }
        }
    }
}
