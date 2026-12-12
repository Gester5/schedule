package ru.kchkpz.schedule

import android.animation.ObjectAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Опциональная защита входа по 4-значному PIN-коду и системной биометрии (#91).
 * По умолчанию полностью ВЫКЛЮЧЕНА — включается пользователем в «Настройки → Безопасность и вход».
 * Хранит только солёный SHA-256 хэш PIN-кода, без сторонних библиотек (pure Android SDK).
 */
object AppLock {
    private const val PREFS = "chkpz_app_lock_v1"
    private const val K_ENABLED = "enabled"
    private const val K_SCOPE = "scope"        // "all" | "private"
    private const val K_SALT = "pin_salt"
    private const val K_HASH = "pin_hash"
    private const val K_BIO = "biometric"
    private const val RELOCK_AFTER_MS = 30_000L

    @Volatile private var sessionUnlocked: Boolean = false
    @Volatile private var lastPausedMs: Long = 0L
    @Volatile private var activeDialog: Dialog? = null
    @Volatile private var activeCancel: CancellationSignal? = null
    @Volatile private var suppressRelockUntilMs: Long = 0L

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(c: Context): Boolean {
        val sp = prefs(c)
        return sp.getBoolean(K_ENABLED, false) && !sp.getString(K_HASH, "").isNullOrBlank()
    }

    /** "all" = всё приложение, "private" = только Сетевой город и Эл. ЮУрГУ. */
    fun scope(c: Context): String =
        if (prefs(c).getString(K_SCOPE, "all") == "private") "private" else "all"

    fun setScope(c: Context, value: String) {
        val clean = if (value == "private") "private" else "all"
        prefs(c).edit().putString(K_SCOPE, clean).apply()
    }

    fun biometricPref(c: Context): Boolean = prefs(c).getBoolean(K_BIO, true)

    fun setBiometricPref(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean(K_BIO, on).apply()
    }

    fun isUnlocked(): Boolean = sessionUnlocked

    fun suppressRelockBriefly(ms: Long = 120_000L) {
        suppressRelockUntilMs = System.currentTimeMillis() + ms
    }

    fun onAppPaused() {
        lastPausedMs = System.currentTimeMillis()
    }

    fun onAppResumed(act: Activity, pal: Palette, haptic: (View) -> Unit) {
        if (!isEnabled(act)) {
            sessionUnlocked = true
            return
        }
        val now = System.currentTimeMillis()
        if (now < suppressRelockUntilMs) {
            suppressRelockUntilMs = 0L
            return
        }
        if (lastPausedMs > 0L && (now - lastPausedMs) >= RELOCK_AFTER_MS) {
            sessionUnlocked = false
        }
        if (!sessionUnlocked && scope(act) == "all") {
            ensureUnlocked(act, pal, haptic, allowCancel = false, subtitle = "Введите PIN или подтвердите биометрией") {}
        }
    }

    fun lockNow(act: Activity, pal: Palette, haptic: (View) -> Unit) {
        if (!isEnabled(act)) return
        sessionUnlocked = false
        ensureUnlocked(act, pal, haptic, allowCancel = scope(act) == "private", subtitle = "Проверка защиты входа") {}
    }

    fun needsSectionUnlock(c: Context, targetSection: Int): Boolean {
        if (!isEnabled(c) || sessionUnlocked) return false
        return when (scope(c)) {
            "all" -> true
            "private" -> targetSection == 1 || targetSection == 3
            else -> false
        }
    }

    fun isBiometricAvailable(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                val bm = c.getSystemService(BiometricManager::class.java)
                bm != null && bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
            } else if (Build.VERSION.SDK_INT == 29) {
                val bm = c.getSystemService(BiometricManager::class.java)
                @Suppress("DEPRECATION")
                bm != null && bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
            } else {
                if (!c.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)) return false
                @Suppress("DEPRECATION")
                val fm = c.getSystemService(android.hardware.fingerprint.FingerprintManager::class.java)
                @Suppress("DEPRECATION")
                fm != null && fm.isHardwareDetected && fm.hasEnrolledFingerprints()
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun sha256Hex(src: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(src.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        return sb.toString()
    }

    private fun randomSaltHex(): String {
        val buf = ByteArray(16)
        SecureRandom().nextBytes(buf)
        val sb = StringBuilder(32)
        for (b in buf) sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        return sb.toString()
    }

    private fun savePin(c: Context, pin: String) {
        val salt = randomSaltHex()
        val hash = sha256Hex("chkpz-pin-v1|$salt|$pin")
        prefs(c).edit()
            .putString(K_SALT, salt)
            .putString(K_HASH, hash)
            .putBoolean(K_ENABLED, true)
            .apply()
        sessionUnlocked = true
    }

    private fun verifyPin(c: Context, pin: String): Boolean {
        val sp = prefs(c)
        val salt = sp.getString(K_SALT, "") ?: ""
        val saved = sp.getString(K_HASH, "") ?: ""
        if (salt.isBlank() || saved.isBlank()) return false
        val actual = sha256Hex("chkpz-pin-v1|$salt|$pin")
        return MessageDigest.isEqual(actual.toByteArray(), saved.toByteArray())
    }

    private fun disableLock(c: Context) {
        prefs(c).edit()
            .putBoolean(K_ENABLED, false)
            .remove(K_SALT)
            .remove(K_HASH)
            .apply()
        sessionUnlocked = true
    }

    private fun launchBiometric(
        act: Activity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFallback: () -> Unit
    ) {
        if (Build.VERSION.SDK_INT < 28 || !isBiometricAvailable(act)) {
            onFallback()
            return
        }
        try {
            activeCancel?.cancel()
            val cs = CancellationSignal()
            activeCancel = cs
            suppressRelockBriefly(30_000L)
            val prompt = BiometricPrompt.Builder(act)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton("Ввести PIN", act.mainExecutor) { _, _ -> onFallback() }
                .build()
            prompt.authenticate(cs, act.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    activeCancel = null
                    if (!act.isFinishing && !act.isDestroyed) onSuccess()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    activeCancel = null
                    if (!act.isFinishing && !act.isDestroyed) onFallback()
                }
                override fun onAuthenticationFailed() {}
            })
        } catch (_: Throwable) {
            onFallback()
        }
    }

    fun dismissActive() {
        try { activeCancel?.cancel() } catch (_: Exception) {}
        activeCancel = null
        try { activeDialog?.dismiss() } catch (_: Exception) {}
        activeDialog = null
    }

    /** Показывает полноэкранное окно разблокировки (PIN + системная биометрия). */
    fun ensureUnlocked(
        act: Activity,
        pal: Palette,
        haptic: (View) -> Unit,
        allowCancel: Boolean,
        subtitle: String = "Подтвердите вход",
        onSuccess: () -> Unit
    ) {
        if (!isEnabled(act) || sessionUnlocked) {
            onSuccess()
            return
        }
        // Если требуется неотменяемая блокировка (например, после фона >30с), принудительно заменяем любой отменяемый диалог
        if (!allowCancel && activeDialog?.isShowing == true) {
            dismissActive()
        }
        showVerifyPinDialog(
            act = act,
            pal = pal,
            haptic = haptic,
            title = if (allowCancel) "Защищённый раздел" else "Расписание ЧКПЗ",
            subtitle = subtitle,
            allowCancel = allowCancel,
            onVerified = {
                sessionUnlocked = true
                onSuccess()
            }
        )
    }

    private fun showVerifyPinDialog(
        act: Activity,
        pal: Palette,
        haptic: (View) -> Unit,
        title: String,
        subtitle: String,
        allowCancel: Boolean,
        onVerified: () -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        if (activeDialog?.isShowing == true) return
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val dlg = Dialog(act, android.R.style.Theme_Material_NoActionBar)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setCancelable(allowCancel)
        dlg.setCanceledOnTouchOutside(false)
        dlg.setOnKeyListener { _, keyCode, ev ->
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK && ev.action == android.view.KeyEvent.ACTION_UP && !allowCancel) {
                act.moveTaskToBack(true)
                true
            } else false
        }

        val canBio = biometricPref(act) && isBiometricAvailable(act)
        val entered = StringBuilder()

        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
            setBackgroundColor(pal.bg)
            setPadding(dp(24), dp(36), dp(24), dp(28))
        }

        root.addView(TextView(act).apply {
            text = "🔒"
            textSize = 32f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        root.addView(TextView(act).apply {
            text = title
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.text)
            gravity = Gravity.CENTER
        })

        val subTv = TextView(act).apply {
            text = subtitle
            textSize = 13f
            setTextColor(pal.muted)
            gravity = Gravity.CENTER
        }
        root.addView(subTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(5)
            bottomMargin = dp(22)
        })

        // 4 индикатора PIN
        val dotsRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val dots = ArrayList<View>(4)
        for (i in 0 until 4) {
            val dot = View(act)
            dots.add(dot)
            dotsRow.addView(dot, LinearLayout.LayoutParams(dp(14), dp(14)).apply {
                leftMargin = dp(9)
                rightMargin = dp(9)
            })
        }
        root.addView(dotsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(28)
        })

        fun paintDots(error: Boolean = false) {
            for (i in 0 until 4) {
                val filled = i < entered.length
                dots[i].background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(
                        when {
                            error -> Color.parseColor("#EF4444")
                            filled -> pal.accent
                            else -> Color.TRANSPARENT
                        }
                    )
                    setStroke(dp(2), if (error) Color.parseColor("#EF4444") else if (filled) pal.accent else pal.border)
                }
            }
        }
        paintDots()

        fun shakeDots() {
            ObjectAnimator.ofFloat(dotsRow, "translationX", 0f, -18f, 18f, -14f, 14f, -6f, 6f, 0f).apply {
                duration = 360L
                start()
            }
        }

        var inputLocked = false
        var pendingReset: Runnable? = null

        fun finishSuccess() {
            pendingReset?.let { dotsRow.removeCallbacks(it) }
            pendingReset = null
            dismissActive()
            onVerified()
        }

        fun onDigit(digit: String) {
            if (inputLocked || entered.length >= 4) return
            entered.append(digit)
            paintDots()
            if (entered.length == 4) {
                val pin = entered.toString()
                if (verifyPin(act, pin)) {
                    finishSuccess()
                } else {
                    inputLocked = true
                    paintDots(error = true)
                    shakeDots()
                    subTv.text = "Неверный PIN-код, попробуйте ещё раз"
                    subTv.setTextColor(Color.parseColor("#EF4444"))
                    pendingReset?.let { dotsRow.removeCallbacks(it) }
                    val r = Runnable {
                        if (!dlg.isShowing) return@Runnable
                        entered.setLength(0)
                        paintDots(false)
                        subTv.text = subtitle
                        subTv.setTextColor(pal.muted)
                        inputLocked = false
                    }
                    pendingReset = r
                    dotsRow.postDelayed(r, 480L)
                }
            }
        }

        // Клавиатура 3×4
        val pad = buildKeypad(
            act = act,
            pal = pal,
            haptic = haptic,
            showBio = canBio,
            onDigit = ::onDigit,
            onBackspace = {
                if (!inputLocked && entered.isNotEmpty()) {
                    entered.deleteCharAt(entered.length - 1)
                    paintDots()
                }
            },
            onBio = {
                launchBiometric(
                    act = act,
                    title = title,
                    subtitle = subtitle,
                    onSuccess = ::finishSuccess,
                    onFallback = {
                        if (dlg.isShowing) {
                            subTv.text = "Используйте 4-значный PIN-код"
                            subTv.setTextColor(pal.muted)
                        }
                    }
                )
            }
        )
        root.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        if (allowCancel) {
            val cancelBtn = TextView(act).apply {
                text = "Отмена"
                textSize = 13.5f
                setTextColor(pal.muted)
                setPadding(dp(20), dp(10), dp(20), dp(10))
                isClickable = true
                setOnClickListener {
                    haptic(this)
                    dismissActive()
                }
            }
            root.addView(cancelBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
            })
        }

        dlg.setContentView(root)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dlg.setOnDismissListener {
            pendingReset?.let { dotsRow.removeCallbacks(it) }
            pendingReset = null
            if (activeDialog === dlg) activeDialog = null
        }
        activeDialog = dlg
        dlg.show()

        if (canBio) {
            root.postDelayed({
                if (dlg.isShowing && !act.isFinishing && !act.isDestroyed) {
                    launchBiometric(
                        act = act,
                        title = title,
                        subtitle = subtitle,
                        onSuccess = ::finishSuccess,
                        onFallback = {
                            if (dlg.isShowing) {
                                subTv.text = "Введите 4-значный PIN-код"
                                subTv.setTextColor(pal.muted)
                            }
                        }
                    )
                }
            }, 220L)
        }
    }

    /** 2-шаговая настройка нового 4-значного PIN-кода. */
    fun showPinSetupDialog(
        act: Activity,
        pal: Palette,
        haptic: (View) -> Unit,
        onSaved: () -> Unit,
        onCancelled: () -> Unit = {}
    ) {
        if (act.isFinishing || act.isDestroyed) return
        dismissActive()
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val dlg = Dialog(act)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        var firstPin = ""
        val entered = StringBuilder()

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = pal.box(pal.modalSurface, pal.border, 22f, d)
            setPadding(dp(20), dp(20), dp(20), dp(18))
        }

        val titleTv = TextView(act).apply {
            text = "Придумайте PIN-код"
            textSize = 17.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.text)
            gravity = Gravity.CENTER
        }
        card.addView(titleTv)

        val subTv = TextView(act).apply {
            text = "Введите 4 цифры для защиты входа"
            textSize = 12.5f
            setTextColor(pal.muted)
            gravity = Gravity.CENTER
        }
        card.addView(subTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
            bottomMargin = dp(18)
        })

        val dotsRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val dots = ArrayList<View>(4)
        for (i in 0 until 4) {
            val dot = View(act)
            dots.add(dot)
            dotsRow.addView(dot, LinearLayout.LayoutParams(dp(13), dp(13)).apply {
                leftMargin = dp(8); rightMargin = dp(8)
            })
        }
        card.addView(dotsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(20)
        })

        fun paintDots(error: Boolean = false) {
            for (i in 0 until 4) {
                val filled = i < entered.length
                dots[i].background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (error) Color.parseColor("#EF4444") else if (filled) pal.accent else Color.TRANSPARENT)
                    setStroke(dp(2), if (error) Color.parseColor("#EF4444") else if (filled) pal.accent else pal.border)
                }
            }
        }
        paintDots()

        var savedDone = false
        var setupLocked = false
        var setupPending: Runnable? = null
        val pad = buildKeypad(
            act = act,
            pal = pal,
            haptic = haptic,
            showBio = false,
            onDigit = { digit ->
                if (setupLocked || entered.length >= 4) return@buildKeypad
                entered.append(digit)
                paintDots()
                if (entered.length == 4) {
                    val code = entered.toString()
                    if (firstPin.isEmpty()) {
                        setupLocked = true
                        firstPin = code
                        setupPending?.let { dotsRow.removeCallbacks(it) }
                        val r = Runnable {
                            if (!dlg.isShowing) return@Runnable
                            entered.setLength(0)
                            paintDots()
                            titleTv.text = "Повторите PIN-код"
                            subTv.text = "Введите те же 4 цифры ещё раз"
                            subTv.setTextColor(pal.muted)
                            setupLocked = false
                        }
                        setupPending = r
                        dotsRow.postDelayed(r, 160L)
                    } else if (code == firstPin) {
                        setupPending?.let { dotsRow.removeCallbacks(it) }
                        setupPending = null
                        savePin(act, code)
                        savedDone = true
                        dismissActive()
                        Toast.makeText(act, "Защита входа включена", Toast.LENGTH_SHORT).show()
                        onSaved()
                    } else {
                        setupLocked = true
                        paintDots(error = true)
                        ObjectAnimator.ofFloat(dotsRow, "translationX", 0f, -16f, 16f, -10f, 10f, 0f).apply {
                            duration = 320L
                            start()
                        }
                        subTv.text = "Коды не совпали — попробуйте ещё раз"
                        subTv.setTextColor(Color.parseColor("#EF4444"))
                        setupPending?.let { dotsRow.removeCallbacks(it) }
                        val r = Runnable {
                            if (!dlg.isShowing) return@Runnable
                            entered.setLength(0)
                            paintDots(false)
                            subTv.text = "Введите те же 4 цифры ещё раз"
                            subTv.setTextColor(pal.muted)
                            setupLocked = false
                        }
                        setupPending = r
                        dotsRow.postDelayed(r, 460L)
                    }
                }
            },
            onBackspace = {
                if (!setupLocked && entered.isNotEmpty()) {
                    entered.deleteCharAt(entered.length - 1)
                    paintDots()
                }
            },
            onBio = {}
        )
        card.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val cancelBtn = TextView(act).apply {
            text = "Отмена"
            textSize = 13f
            setTextColor(pal.muted)
            setPadding(dp(18), dp(10), dp(18), dp(4))
            isClickable = true
            setOnClickListener {
                haptic(this)
                dlg.dismiss()
            }
        }
        card.addView(cancelBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        dlg.setContentView(card)
        dlg.window?.setLayout((act.resources.displayMetrics.widthPixels * 0.90f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.setOnDismissListener {
            setupPending?.let { dotsRow.removeCallbacks(it) }
            setupPending = null
            if (activeDialog === dlg) activeDialog = null
            if (!savedDone) onCancelled()
        }
        activeDialog = dlg
        dlg.show()
    }

    private fun buildKeypad(
        act: Activity,
        pal: Palette,
        haptic: (View) -> Unit,
        showBio: Boolean,
        onDigit: (String) -> Unit,
        onBackspace: () -> Unit,
        onBio: () -> Unit
    ): View {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val keySize = dp(62)
        val gap = dp(12)

        val grid = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf(if (showBio) "BIO" else "", "0", "DEL")
        )
        for ((rIdx, rowKeys) in rows.withIndex()) {
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            for ((cIdx, k) in rowKeys.withIndex()) {
                val lp = LinearLayout.LayoutParams(keySize, keySize).apply {
                    if (cIdx < 2) rightMargin = gap
                }
                if (k.isEmpty()) {
                    row.addView(View(act), lp)
                    continue
                }
                val btn = TextView(act).apply {
                    text = when (k) {
                        "BIO" -> "☝"
                        "DEL" -> "⌫"
                        else -> k
                    }
                    textSize = when (k) {
                        "BIO" -> 22f
                        "DEL" -> 20f
                        else -> 22f
                    }
                    gravity = Gravity.CENTER
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    setTextColor(if (k == "BIO") pal.accent else pal.text)
                    val bgFill = if (k == "BIO" || k == "DEL") Color.TRANSPARENT else pal.badgeBg
                    val bgStroke = if (k == "BIO" || k == "DEL") 0 else pal.border
                    background = pal.ripple(pal.box(bgFill, bgStroke, 31f, d))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        haptic(this)
                        when (k) {
                            "BIO" -> onBio()
                            "DEL" -> onBackspace()
                            else -> onDigit(k)
                        }
                    }
                }
                row.addView(btn, lp)
            }
            grid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (rIdx < 3) bottomMargin = dp(10)
            })
        }
        return grid
    }

    /** Карточка «Безопасность и вход» в экране «Настройки». */
    fun buildSettingsCard(
        act: Activity,
        pal: Palette,
        cardFill: Int,
        haptic: (View) -> Unit,
        onChanged: () -> Unit
    ): View {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun lpMatchWrap(top: Int = 0, bottom: Int = 0) =
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = top; bottomMargin = bottom
            }

        val enabled = isEnabled(act)
        val curScope = scope(act)
        val hasBio = isBiometricAvailable(act)

        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(cardFill, pal.border, 18f, d)
            setPadding(dp(16), dp(15), dp(16), dp(15))
            elevation = dp(3).toFloat()
        }

        val head = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(act).apply {
            text = "🔒 Безопасность и вход"
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.text)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(act).apply {
            text = if (enabled) "Вкл." else "По желанию"
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(if (enabled) pal.accent else pal.muted)
            background = pal.box(
                if (enabled) pal.accentAlpha(if (pal.light) 0x18 else 0x24) else pal.badgeBg,
                if (enabled) pal.accentAlpha(0x55) else pal.border,
                8f,
                d
            )
            setPadding(dp(8), dp(3), dp(8), dp(3))
        })
        panel.addView(head, lpMatchWrap(bottom = dp(6)))

        panel.addView(TextView(act).apply {
            text = "Выключена по умолчанию. Можно защитить вход 4-значным PIN-кодом и отпечатком или лицом."
            textSize = 12f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(10)))

        // Главный тумблер включения / выключения
        val toggleRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toggleRow.addView(TextView(act).apply {
            text = "Вход по PIN / биометрии"
            textSize = 13.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val sw = Switch(act).apply {
            isChecked = enabled
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.accentRaw, pal.muted)
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.accentAlpha(0x66), pal.switchOffTrack)
            )
        }
        var ignoreSwitch = false
        sw.setOnCheckedChangeListener { btn, checked ->
            if (ignoreSwitch) return@setOnCheckedChangeListener
            haptic(btn)
            ignoreSwitch = true
            sw.isChecked = !checked
            ignoreSwitch = false
            if (checked) {
                showPinSetupDialog(act, pal, haptic, onSaved = onChanged, onCancelled = {})
            } else {
                showVerifyPinDialog(
                    act = act,
                    pal = pal,
                    haptic = haptic,
                    title = "Отключить защиту?",
                    subtitle = "Подтвердите текущий PIN или биометрию",
                    allowCancel = true,
                    onVerified = {
                        disableLock(act)
                        Toast.makeText(act, "Защита входа отключена", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                )
            }
        }
        toggleRow.addView(sw)
        panel.addView(toggleRow, lpMatchWrap(bottom = if (enabled) dp(12) else 0))

        if (enabled) {
            panel.addView(View(act).apply { setBackgroundColor(pal.divider) }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)
            ).apply { bottomMargin = dp(10) })

            panel.addView(TextView(act).apply {
                text = "Что защищать"
                textSize = 12f
                setTextColor(pal.muted)
            }, lpMatchWrap(bottom = dp(6)))

            val seg = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("all" to "Всё приложение", "private" to "Только СГО и ЮУрГУ").forEachIndexed { idx, (id, lbl) ->
                val active = curScope == id
                val btn = TextView(act).apply {
                    text = lbl
                    textSize = 12f
                    gravity = Gravity.CENTER
                    typeface = Typeface.create("sans-serif-medium", if (active) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (active) pal.primaryFg else pal.text2)
                    background = if (active) pal.primaryBtnBg(11f, d) else pal.ripple(pal.box(pal.badgeBg, pal.border, 11f, d))
                    setPadding(dp(8), dp(9), dp(8), dp(9))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        if (curScope == id) return@setOnClickListener
                        haptic(this)
                        setScope(act, id)
                        onChanged()
                    }
                }
                seg.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx == 0) rightMargin = dp(8)
                })
            }
            panel.addView(seg, lpMatchWrap(bottom = dp(10)))

            if (hasBio) {
                val bioRow = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                bioRow.addView(TextView(act).apply {
                    text = "Отпечаток / лицо (биометрия)"
                    textSize = 13f
                    setTextColor(pal.text2)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                bioRow.addView(Switch(act).apply {
                    isChecked = biometricPref(act)
                    thumbTintList = ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(pal.accentRaw, pal.muted)
                    )
                    trackTintList = ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(pal.accentAlpha(0x66), pal.switchOffTrack)
                    )
                    setOnCheckedChangeListener { _, on ->
                        setBiometricPref(act, on)
                    }
                })
                panel.addView(bioRow, lpMatchWrap(bottom = dp(10)))
            }

            val actRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            val changeBtn = TextView(act).apply {
                text = "Сменить PIN"
                textSize = 12.5f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(pal.text)
                background = pal.ripple(pal.box(pal.badgeBg, pal.border, 11f, d))
                setPadding(dp(10), dp(9), dp(10), dp(9))
                isClickable = true
                setOnClickListener {
                    haptic(this)
                    showVerifyPinDialog(
                        act = act,
                        pal = pal,
                        haptic = haptic,
                        title = "Смена PIN-кода",
                        subtitle = "Подтвердите текущий PIN",
                        allowCancel = true,
                        onVerified = {
                            showPinSetupDialog(act, pal, haptic, onSaved = onChanged)
                        }
                    )
                }
            }
            val testBtn = TextView(act).apply {
                text = "Заблокировать"
                textSize = 12.5f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(pal.accent)
                background = pal.ripple(pal.box(pal.accentAlpha(if (pal.light) 0x16 else 0x22), pal.accentAlpha(0x52), 11f, d))
                setPadding(dp(10), dp(9), dp(10), dp(9))
                isClickable = true
                setOnClickListener {
                    haptic(this)
                    lockNow(act, pal, haptic)
                }
            }
            actRow.addView(changeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            actRow.addView(testBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            panel.addView(actRow, lpMatchWrap())
        }

        return panel
    }
}
