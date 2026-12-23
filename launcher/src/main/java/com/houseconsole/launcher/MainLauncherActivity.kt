package com.houseconsole.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsetsController
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Minimal 3-tile Android Home launcher built for wall tablets:
 * - Shows ONLY House Console, Home Assistant, and YouTube Music (zero suggested/system clutter).
 * - Automatically opens House Console after 30 seconds of inactivity (configurable via hidden admin menu).
 * - Long-press the clock header to access Android Settings, Play Store, idle timeout, and auto-return options.
 */
class MainLauncherActivity : Activity() {

    private data class TileSpec(
        val title: String,
        val subtitle: String,
        val packageName: String,
        val accentColor: Int,
        val primary: Boolean = false,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("h:mm", Locale.getDefault())
    private val amPmFmt = SimpleDateFormat("a", Locale.getDefault())
    private val dateFmt = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault())

    private lateinit var clockView: TextView
    private lateinit var dateView: TextView
    private lateinit var countdownPill: TextView
    private lateinit var tilesContainer: LinearLayout

    private var lastTouchElapsedMs: Long = 0L
    private var countdownPaused: Boolean = false
    private var adminDialogOpen: Boolean = false
    private var resumed: Boolean = false
    private var secretTapCount: Int = 0
    private var secretTapWindowMs: Long = 0L

    private val tickRunnable = object : Runnable {
        override fun run() {
            updateClock()
            updateCountdown()
            handler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                // Standard launcher behavior: swallow Back on the home screen.
            }
        }
        buildUi()
        applySystemBars()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        countdownPaused = false
        lastTouchElapsedMs = SystemClock.elapsedRealtime()
        rebuildTiles()
        updateClock()
        updateCountdown()
        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(tickRunnable)
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        buildUi()
        applySystemBars()
        updateClock()
        updateCountdown()
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Swallow Back on the Home launcher (API 28–32 fallback; API 33+ uses OnBackInvokedDispatcher).
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.action == MotionEvent.ACTION_DOWN) {
            lastTouchElapsedMs = SystemClock.elapsedRealtime()
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun isDarkMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun applySystemBars() {
        val dark = isDarkMode()
        val bg = if (dark) Color.parseColor("#0B0F17") else Color.parseColor("#F4F6FA")
        window.setBackgroundDrawable(ColorDrawable(bg))
        @Suppress("DEPRECATION")
        window.statusBarColor = bg
        @Suppress("DEPRECATION")
        window.navigationBarColor = bg
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.decorView.post {
                runCatching {
                    window.insetsController?.setSystemBarsAppearance(
                        if (dark) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    )
                }
            }
        }
    }

    private fun buildUi() {
        val dark = isDarkMode()
        val bgColor = if (dark) Color.parseColor("#0B0F17") else Color.parseColor("#F4F6FA")
        val inkColor = if (dark) Color.parseColor("#F8FAFC") else Color.parseColor("#0F172A")
        val mutedColor = if (dark) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
        val pillBg = if (dark) Color.parseColor("#161E2E") else Color.parseColor("#E8EEF7")
        val pillStroke = if (dark) Color.parseColor("#253047") else Color.parseColor("#D4DFEE")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setBackgroundColor(bgColor)
            setPadding(dp(32), dp(40), dp(32), dp(28))
            fitsSystemWindows = true
        }

        // Top clock & date header (secret admin trigger: long-press clock or 5-tap date)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
            setOnClickListener {
                val now = SystemClock.elapsedRealtime()
                if (now - secretTapWindowMs > 2_500L) secretTapCount = 0
                secretTapWindowMs = now
                secretTapCount++
                if (secretTapCount >= 5) {
                    secretTapCount = 0
                    showAdminMenu()
                }
            }
            setOnLongClickListener {
                secretTapCount = 0
                showAdminMenu()
                true
            }
        }

        clockView = TextView(this).apply {
            setTextColor(inkColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 62f)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            letterSpacing = -0.03f
            gravity = Gravity.CENTER
        }
        dateView = TextView(this).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
        }
        header.addView(clockView)
        header.addView(dateView)
        root.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Spacer pushes tiles to visual center
        root.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        // Responsive 2-tile row (landscape) or column (portrait)
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            resources.configuration.screenWidthDp >= 720
        tilesContainer = LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
            setPadding(dp(16), dp(14), dp(16), dp(22))
        }
        val maxContainerWidth = if (landscape) dp(712) else dp(472)
        val containerLp = LinearLayout.LayoutParams(
            minOf(resources.displayMetrics.widthPixels - dp(32), maxContainerWidth),
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { gravity = Gravity.CENTER_HORIZONTAL }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipChildren = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(
                LinearLayout(this@MainLauncherActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    clipChildren = false
                    clipToPadding = false
                    addView(tilesContainer, containerLp)
                },
            )
        }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        root.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        // Bottom subtle auto-open countdown pill
        countdownPill = TextView(this).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(11), dp(20), dp(11))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999).toFloat()
                setColor(pillBg)
                setStroke(dp(1), pillStroke)
            }
            setOnClickListener {
                countdownPaused = !countdownPaused
                lastTouchElapsedMs = SystemClock.elapsedRealtime()
                updateCountdown()
            }
            setOnLongClickListener {
                showAdminMenu()
                true
            }
        }
        root.addView(
            countdownPill,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
            },
        )

        setContentView(root)
        rebuildTiles()
    }

    private fun rebuildTiles() {
        if (!::tilesContainer.isInitialized) return
        tilesContainer.removeAllViews()
        val landscape = tilesContainer.orientation == LinearLayout.HORIZONTAL
        val housePkg = LauncherPrefs.resolveHousePackage(this)
        val tiles = listOf(
            TileSpec(
                title = "House Console",
                subtitle = "Home control & dashboard",
                packageName = housePkg,
                accentColor = Color.parseColor("#3B82F6"),
                primary = true,
            ),
            TileSpec(
                title = "YouTube Music",
                subtitle = "Music & playlists",
                packageName = LauncherPrefs.PKG_YOUTUBE_MUSIC,
                accentColor = Color.parseColor("#EF4444"),
            ),
        )

        tiles.forEachIndexed { idx, spec ->
            val card = buildTileCard(spec, landscape)
            val lp = if (landscape) {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = if (idx == 0) 0 else dp(20)
                }
            } else {
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = if (idx == 0) 0 else dp(16)
                }
            }
            tilesContainer.addView(card, lp)
        }
    }

    private fun buildTileCard(spec: TileSpec, landscape: Boolean): View {
        val dark = isDarkMode()
        val cardBg = if (dark) Color.parseColor("#131A29") else Color.parseColor("#FFFFFF")
        val inkColor = if (dark) Color.parseColor("#F8FAFC") else Color.parseColor("#0F172A")
        val mutedColor = if (dark) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")

        val card = LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (landscape) Gravity.CENTER else Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(28))
            if (landscape) minimumHeight = dp(248)
            elevation = dp(if (dark) 0 else 6).toFloat()
            outlineAmbientShadowColor = Color.parseColor("#240F172A")
            outlineSpotShadowColor = Color.parseColor("#2E0F172A")
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(cardBg)
                if (dark) {
                    setStroke(dp(1), Color.parseColor("#243047"))
                }
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { v ->
                v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).withEndAction {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    if (!LauncherPrefs.launchPackage(this@MainLauncherActivity, spec.packageName)) {
                        Toast.makeText(this@MainLauncherActivity, "${spec.title} isn't installed", Toast.LENGTH_SHORT).show()
                    }
                }.start()
            }
        }

        // App icon badge
        val iconFrame = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(22).toFloat()
                setColor(withAlpha(spec.accentColor, if (dark) 0x26 else 0x18))
            }
        }
        val iconView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (spec.primary) {
                // Render our crisp native vector House Console mark directly so OEM icon caches never pixelate it
                setImageResource(R.drawable.ic_house_console_tile)
            } else {
                val appIcon = loadHighResAppIcon(spec.packageName)
                if (appIcon != null) {
                    setImageDrawable(appIcon)
                } else {
                    setImageResource(R.drawable.ic_wall_launcher)
                }
            }
        }
        val iconSize = if (spec.primary) {
            if (landscape) dp(58) else dp(46)
        } else {
            if (landscape) dp(64) else dp(52)
        }
        val frameSize = if (landscape) dp(88) else dp(70)
        iconFrame.addView(iconView, LinearLayout.LayoutParams(iconSize, iconSize))
        card.addView(iconFrame, LinearLayout.LayoutParams(frameSize, frameSize))

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (landscape) Gravity.CENTER_HORIZONTAL else Gravity.START
        }
        val titleView = TextView(this).apply {
            text = spec.title
            setTextColor(inkColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (landscape) 19f else 19f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = if (landscape) Gravity.CENTER else Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subView = TextView(this).apply {
            text = spec.subtitle
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = if (landscape) Gravity.CENTER else Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(titleView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        textCol.addView(subView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        val textLp = if (landscape) {
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(18)
            }
        } else {
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(20)
            }
        }
        card.addView(textCol, textLp)
        return card
    }

    private fun loadHighResAppIcon(packageName: String): android.graphics.drawable.Drawable? {
        val hiDpi = android.util.DisplayMetrics.DENSITY_XXXHIGH
        val launcherApps = getSystemService(android.content.pm.LauncherApps::class.java)
        val fromLauncher = runCatching {
            launcherApps?.getActivityList(packageName, android.os.Process.myUserHandle())
                ?.firstOrNull()
                ?.getBadgedIcon(hiDpi)
        }.getOrNull()
        if (fromLauncher != null) return fromLauncher

        val fromRes = runCatching {
            val info = packageManager.getApplicationInfo(packageName, 0)
            if (info.icon != 0) {
                packageManager.getResourcesForApplication(info)
                    .getDrawableForDensity(info.icon, hiDpi, theme)
            } else null
        }.getOrNull()
        if (fromRes != null) return fromRes

        return runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
    }

    private fun updateClock() {
        if (!::clockView.isInitialized) return
        val now = Date()
        clockView.text = "${timeFmt.format(now)} ${amPmFmt.format(now).lowercase(Locale.getDefault())}"
        dateView.text = dateFmt.format(now)
    }

    private fun updateCountdown() {
        if (!::countdownPill.isInitialized) return
        val idleSec = LauncherPrefs.idleSeconds(this)
        if (idleSec <= 0) {
            countdownPill.visibility = View.INVISIBLE
            return
        }
        countdownPill.visibility = View.VISIBLE
        if (countdownPaused || adminDialogOpen) {
            countdownPill.text = "Auto-open paused · Tap to resume"
            return
        }
        val elapsedSec = ((SystemClock.elapsedRealtime() - lastTouchElapsedMs) / 1_000L).toInt()
        val remaining = (idleSec - elapsedSec).coerceAtLeast(0)
        if (remaining <= 0 && resumed) {
            countdownPill.text = "Opening House Console…"
            lastTouchElapsedMs = SystemClock.elapsedRealtime()
            LauncherPrefs.launchHouseConsole(this)
        } else {
            countdownPill.text = "Opening House Console in ${remaining}s · Tap to pause"
        }
    }

    private fun showAdminMenu() {
        if (LauncherPrefs.hasAdminPin(this)) {
            promptAdminPin { showAdminMenuUnlocked() }
        } else {
            showAdminMenuUnlocked()
        }
    }

    private fun promptAdminPin(onUnlocked: () -> Unit) {
        adminDialogOpen = true
        updateCountdown()
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Enter Admin PIN"
        }
        AlertDialog.Builder(this)
            .setTitle("Tablet Admin PIN")
            .setView(input)
            .setPositiveButton("Unlock") { _, _ ->
                val err = LauncherPrefs.verifyAdminPin(this, input.text.toString())
                if (err == null) {
                    onUnlocked()
                } else {
                    Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener {
                adminDialogOpen = false
                lastTouchElapsedMs = SystemClock.elapsedRealtime()
                updateCountdown()
            }
            .show()
    }

    private fun showSetAdminPinDialog() {
        adminDialogOpen = true
        updateCountdown()
        val hasPin = LauncherPrefs.hasAdminPin(this)
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "4–8 digit PIN (leave blank to clear)"
        }
        AlertDialog.Builder(this)
            .setTitle(if (hasPin) "Change / Clear Admin PIN" else "Set Tablet Admin PIN")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isEmpty()) {
                    LauncherPrefs.setAdminPin(this, null)
                    Toast.makeText(this, "Admin PIN cleared", Toast.LENGTH_SHORT).show()
                } else if (raw.length in 4..8 && raw.all(Char::isDigit)) {
                    LauncherPrefs.setAdminPin(this, raw)
                    Toast.makeText(this, "Admin PIN saved", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Enter 4–8 digits", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener {
                adminDialogOpen = false
                lastTouchElapsedMs = SystemClock.elapsedRealtime()
                updateCountdown()
            }
            .show()
    }

    private fun showAdminMenuUnlocked() {
        adminDialogOpen = true
        updateCountdown()
        val idleSec = LauncherPrefs.idleSeconds(this)
        val idleLabel = if (idleSec <= 0) "Off" else "${idleSec}s"
        val autoOther = LauncherPrefs.returnFromOtherApps(this)
        val serviceLive = WallIdleService.isRunning
        val waitMusic = LauncherPrefs.waitWhileMusicPlays(this)
        val hasPin = LauncherPrefs.hasAdminPin(this)

        val items = arrayOf(
            "All Installed Apps…",
            "Open Home Assistant",
            "Open Android Settings",
            "Open Play Store",
            "Idle auto-open timer: $idleLabel",
            "Auto-return from other apps: ${if (autoOther && serviceLive) "On" else if (autoOther) "Needs Accessibility" else "Off"}",
            "Stay in YouTube Music while audio plays: ${if (waitMusic) "On" else "Off"}",
            "Default Home App Settings",
            "Admin PIN: ${if (hasPin) "Set (change/clear)" else "Off (set PIN)"}",
        )

        AlertDialog.Builder(this)
            .setTitle("Tablet Admin")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showAllAppsDialog()
                    1 -> {
                        if (!LauncherPrefs.launchPackage(this, LauncherPrefs.PKG_HOME_ASSISTANT)) {
                            Toast.makeText(this, "Home Assistant isn't installed", Toast.LENGTH_SHORT).show()
                        }
                    }
                    2 -> runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    3 -> LauncherPrefs.launchPackage(this, LauncherPrefs.PKG_PLAY_STORE)
                    4 -> showIdleTimerPicker()
                    5 -> {
                        if (!WallIdleService.isRunning) {
                            LauncherPrefs.setReturnFromOtherApps(this, true)
                            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                            Toast.makeText(this, "Enable \"Wall Launcher Auto-Return\" in Accessibility", Toast.LENGTH_LONG).show()
                        } else {
                            LauncherPrefs.setReturnFromOtherApps(this, !autoOther)
                            Toast.makeText(
                                this,
                                if (!autoOther) "Auto-return from other apps enabled" else "Auto-return from other apps disabled",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    6 -> {
                        LauncherPrefs.setWaitWhileMusicPlays(this, !waitMusic)
                        Toast.makeText(
                            this,
                            if (!waitMusic) "Will stay in YouTube Music while audio plays" else "Will return to House Console after idle even while playing",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    7 -> runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
                    8 -> showSetAdminPinDialog()
                }
            }
            .setNegativeButton("Close", null)
            .setOnDismissListener {
                adminDialogOpen = false
                lastTouchElapsedMs = SystemClock.elapsedRealtime()
                updateCountdown()
            }
            .show()
    }

    private fun showAllAppsDialog() {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(query, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val label = ri.loadLabel(packageManager)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                label to pkg
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase(Locale.getDefault()) }

        if (apps.isEmpty()) {
            Toast.makeText(this, "No other apps found", Toast.LENGTH_SHORT).show()
            return
        }
        adminDialogOpen = true
        AlertDialog.Builder(this)
            .setTitle("All Installed Apps (${apps.size})")
            .setItems(apps.map { it.first }.toTypedArray()) { _, which ->
                LauncherPrefs.launchPackage(this, apps[which].second)
            }
            .setNegativeButton("Close", null)
            .setOnDismissListener {
                adminDialogOpen = false
                lastTouchElapsedMs = SystemClock.elapsedRealtime()
                updateCountdown()
            }
            .show()
    }

    private fun showIdleTimerPicker() {
        val options = listOf(15 to "15 seconds", 30 to "30 seconds (Recommended)", 60 to "60 seconds", 120 to "2 minutes", 0 to "Off")
        val cur = LauncherPrefs.idleSeconds(this)
        val checked = options.indexOfFirst { it.first == cur }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Auto-open House Console after idle")
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), checked) { dlg, which ->
                LauncherPrefs.setIdleSeconds(this, options[which].first)
                lastTouchElapsedMs = SystemClock.elapsedRealtime()
                updateCountdown()
                dlg.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()
}
