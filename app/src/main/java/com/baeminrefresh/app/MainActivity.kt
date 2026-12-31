package com.baeminrefresh.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs

    private lateinit var stepApp: StepCard
    private lateinit var stepOverlay: StepCard
    private lateinit var stepAccessibility: StepCard
    private var stepNotification: StepCard? = null
    private lateinit var stepBattery: StepCard

    private lateinit var progressText: TextView
    private lateinit var floatingSwitch: MaterialSwitch
    private lateinit var floatingStatus: TextView
    private var updatingSwitch = false
    private var forceShowSteps = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) openNotificationSettings()
            refresh()
        }

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(this, "마이크 권한이 없으면 음성 입력이 안 돼요", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        setupEdgeToEdge()

        progressText = findViewById(R.id.progress_text)
        floatingSwitch = findViewById(R.id.floating_switch)
        floatingStatus = findViewById(R.id.floating_status)

        buildSteps()
        setupFloatingControls()
        findViewById<TextView>(R.id.help_text).text = HELP_TEXT

        findViewById<MaterialButton>(R.id.add_sticker_button).setOnClickListener { showStickerPicker() }
        findViewById<MaterialButton>(R.id.add_restart_app_button).setOnClickListener { showRestartAppPicker() }
        findViewById<MaterialButton>(R.id.add_folder_button).setOnClickListener { showFolderCreator() }
        findViewById<MaterialButton>(R.id.lock_button).setOnClickListener { showLockPicker() }
        findViewById<MaterialButton>(R.id.water_keys_button).setOnClickListener { showWaterPicker() }
        if (!Features.PEE) {
            findViewById<View>(R.id.water_keys_button).visibility = View.GONE
            findViewById<View>(R.id.water_keys_summary).visibility = View.GONE
        }

        val labSwitch = findViewById<MaterialSwitch>(R.id.lab_landscape_switch)
        labSwitch.isChecked = prefs.labPauseStickersLandscape
        labSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.labPauseStickersLandscape = checked
        }

        val captureSwitch = findViewById<MaterialSwitch>(R.id.capture_switch)
        captureSwitch.isChecked = prefs.captureButtonEnabled
        captureSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.captureButtonEnabled = checked
            if (checked && !FloatingService.isRunning) {
                Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 카메라 버튼이 나타나요", Toast.LENGTH_LONG).show()
            }
        }

        val voiceSwitch = findViewById<MaterialSwitch>(R.id.voice_switch)
        voiceSwitch.isChecked = prefs.voiceButtonEnabled
        voiceSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.voiceButtonEnabled = checked
            if (checked) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    micPermission.launch(Manifest.permission.RECORD_AUDIO)
                }
                if (!FloatingService.isRunning) {
                    Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 마이크 버튼이 나타나요", Toast.LENGTH_LONG).show()
                }
            }
        }

        val voiceOfflineSwitch = findViewById<MaterialSwitch>(R.id.voice_offline_switch)
        voiceOfflineSwitch.isChecked = prefs.voiceOffline
        voiceOfflineSwitch.setOnCheckedChangeListener { _, checked -> prefs.voiceOffline = checked }
        val voiceGeminiSwitch = findViewById<MaterialSwitch>(R.id.voice_gemini_switch)
        voiceGeminiSwitch.isChecked = prefs.voiceGemini
        voiceGeminiSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.voiceGemini = checked
            if (checked && prefs.replyPassword.isEmpty()) {
                Toast.makeText(this, "아래 '답변 추천' 칸에 비밀번호를 먼저 넣어 주세요", Toast.LENGTH_LONG).show()
            }
        }

        setupKakaoDismiss()
        setupCallBoost()
        setupOptimizer()
        setupDiary()
        setupReply()
        setupKeepAlive()
        setupScreenRec()
        setupVolumeButtons()
        setupShopButton()
        setupPasteButton()
        setupTextButtons()
        setupMediaQuality()

        if (Features.PEE) {
            findViewById<View>(R.id.pee_card).visibility = View.VISIBLE
            val peeSwitch = findViewById<MaterialSwitch>(R.id.pee_switch)
            peeSwitch.isChecked = prefs.peeTrackerEnabled
            peeSwitch.setOnCheckedChangeListener { _, checked ->
                if (checked && prefs.peeLastReset <= 0L) prefs.peeLastReset = System.currentTimeMillis()
                prefs.peeTrackerEnabled = checked
                if (checked && !FloatingService.isRunning) {
                    Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 물방울 버튼이 나타나요", Toast.LENGTH_LONG).show()
                }
            }
            findViewById<MaterialButton>(R.id.pee_reset_button).setOnClickListener {
                prefs.peeLastReset = System.currentTimeMillis()
            }
            val waterModeSwitch = findViewById<MaterialSwitch>(R.id.water_mode_switch)
            waterModeSwitch.isChecked = prefs.waterModeEnabled
            waterModeSwitch.setOnCheckedChangeListener { _, checked ->
                prefs.waterModeEnabled = checked
                refreshKeepAlive()
                if (checked && !prefs.peeTrackerEnabled) {
                    Toast.makeText(this, "워터 타이머를 켜야 물방울 버튼이 나와요", Toast.LENGTH_LONG).show()
                }
            }
        }

        if (!prefs.welcomeShown) showWelcome()
    }

    override fun onResume() {
        super.onResume()
        refreshReplyDebug()
        refreshKeepAlive()
        refreshCallBoostDebug()
        updateKeyPickerSummary()
        if (prefs.targetPackage == null) {
            TargetApps.detectBaeminConnect(this)?.let { prefs.targetPackage = it.packageName }
        }
        refresh()
        renderStickers()
        renderRestartApps()
        PhoneOptimizer.addListener(optimizerListener)
        refreshOptimizer()
    }

    override fun onPause() {
        PhoneOptimizer.removeListener(optimizerListener)
        super.onPause()
    }

    // ---------------- 앱 스티커 ----------------

    private fun renderStickers() {
        val container = findViewById<LinearLayout>(R.id.sticker_container)
        container.removeAllViews()
        val stickers = prefs.getStickers()
        if (stickers.isEmpty()) return
        val inflater = LayoutInflater.from(this)
        for (s in stickers) {
            val label = TargetApps.labelOfId(this, s.packageName)
            val row = inflater.inflate(R.layout.item_sticker, container, false)
            val iconView = row.findViewById<android.widget.ImageView>(R.id.sticker_icon)
            val icon = TargetApps.iconOf(this, s.packageName)
            if (icon != null) iconView.setImageDrawable(icon) else iconView.setImageResource(R.drawable.ic_refresh)
            row.findViewById<TextView>(R.id.sticker_label).text = label ?: s.packageName
            row.findViewById<View>(R.id.sticker_remove).setOnClickListener {
                prefs.removeSticker(s.packageName)
                renderStickers()
            }
            container.addView(row)
        }
    }

    private fun showStickerPicker() {
        val existing = prefs.getStickers().map { it.packageName }.toSet()
        val apps = TargetApps.launchableAppsAllProfiles(this).filter { it.packageName !in existing }.toMutableList()
        // 삼성 보안 폴더 앱은 목록에 안 보여서, 이름을 적어 추가한다
        // 보안 폴더 앱은 이 목록에 안 나온다(삼성이 안 보여 줌) → 이름을 적어 추가하는 항목을 맨 위에
        if (TargetApps.secureFolderInstalled(this) || android.os.Build.MANUFACTURER.equals("samsung", true))
            apps.add(0, AppEntry("🔐 보안 폴더 안의 앱 추가 (이 목록엔 안 나와요)", SF_ADD))
        if (apps.isEmpty()) {
            Toast.makeText(this, "추가할 앱이 없어요", Toast.LENGTH_SHORT).show()
            return
        }
        val iconSize = (36 * resources.displayMetrics.density).toInt()
        val pad = (12 * resources.displayMetrics.density).toInt()
        val adapter = object : android.widget.ArrayAdapter<AppEntry>(
            this, android.R.layout.select_dialog_item, android.R.id.text1, apps
        ) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                val tv = v.findViewById<TextView>(android.R.id.text1)
                tv.text = apps[position].label
                val icon = if (apps[position].packageName == SF_ADD || apps[position].packageName.startsWith(TargetApps.UNLOCK_PREFIX)) null
                    else TargetApps.iconOf(this@MainActivity, apps[position].packageName)
                icon?.setBounds(0, 0, iconSize, iconSize)
                tv.setCompoundDrawables(icon, null, null, null)
                tv.compoundDrawablePadding = pad
                return v
            }
        }
        AlertDialog.Builder(this)
            .setTitle("스티커로 만들 앱을 고르세요")
            .setAdapter(adapter) { _, which ->
                if (apps[which].packageName == SF_ADD) { showSecureFolderAdd(existing); return@setAdapter }
                if (apps[which].packageName.startsWith(TargetApps.UNLOCK_PREFIX)) {
                    val serial = apps[which].packageName.removePrefix(TargetApps.UNLOCK_PREFIX).toLongOrNull() ?: return@setAdapter
                    if (TargetApps.unlockProfile(this, serial))
                        Toast.makeText(this, "잠금을 푼 뒤 돌아와서 '스티커 추가'를 다시 눌러 주세요", Toast.LENGTH_LONG).show()
                    else Toast.makeText(this, "프로필을 열지 못했어요. 보안 폴더를 직접 한 번 열어 주세요", Toast.LENGTH_LONG).show()
                    return@setAdapter
                }
                prefs.addSticker(apps[which].packageName)
                renderStickers()
                if (!FloatingService.isRunning || !Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 스티커가 화면에 나타나요", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 보안 폴더 앱 스티커: 보안 폴더 화면에 보이는 앱 이름을 적게 한다 */
    private fun showSecureFolderAdd(existing: Set<String>) {
        val input = android.widget.EditText(this).apply {
            hint = "예: 피클"
            setSingleLine()
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        AlertDialog.Builder(this)
            .setTitle("보안 폴더 안의 앱")
            .setMessage("보안 폴더 화면에서 앱 아이콘 아래 적힌 이름을 그대로 적어 주세요 (예: 피클).\n내가 붙인 별명 말고 화면 글자여야 찾을 수 있어요.\n스티커를 누르면 보안 폴더를 열고(잠금 풀기) 그 앱을 대신 눌러 줘요(접근성 필요).")
            .setView(box)
            .setPositiveButton("추가") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                val id = "sf:$name"
                if (id in existing) {
                    Toast.makeText(this, "이미 있는 스티커예요", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                prefs.addSticker(id)
                renderStickers()
                if (!FloatingService.isRunning || !Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 스티커가 화면에 나타나요", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    // ---------------- 리프레시 앱 ----------------

    private fun renderRestartApps() {
        val container = findViewById<LinearLayout>(R.id.restart_app_container)
        container.removeAllViews()
        val apps = prefs.getRestartApps()
        if (apps.isEmpty()) return
        val inflater = LayoutInflater.from(this)
        for (a in apps) {
            val label = TargetApps.labelOf(this, a.packageName)
            val row = inflater.inflate(R.layout.item_sticker, container, false)
            val iconView = row.findViewById<android.widget.ImageView>(R.id.sticker_icon)
            try {
                iconView.setImageDrawable(packageManager.getApplicationIcon(a.packageName))
            } catch (e: Exception) {
                iconView.setImageResource(R.drawable.ic_refresh)
            }
            row.findViewById<TextView>(R.id.sticker_label).text = label ?: a.packageName
            row.findViewById<View>(R.id.sticker_remove).setOnClickListener {
                prefs.removeRestartApp(a.packageName)
                renderRestartApps()
            }
            container.addView(row)
        }
    }

    private fun showRestartAppPicker() {
        val existing = prefs.getRestartApps().map { it.packageName }.toSet()
        val apps = TargetApps.launchableApps(this).filter { it.packageName !in existing }
        if (apps.isEmpty()) {
            Toast.makeText(this, "추가할 앱이 없어요", Toast.LENGTH_SHORT).show()
            return
        }
        val iconSize = (36 * resources.displayMetrics.density).toInt()
        val pad = (12 * resources.displayMetrics.density).toInt()
        val adapter = object : android.widget.ArrayAdapter<AppEntry>(
            this, android.R.layout.select_dialog_item, android.R.id.text1, apps
        ) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                val tv = v.findViewById<TextView>(android.R.id.text1)
                tv.text = apps[position].label
                val icon = try {
                    packageManager.getApplicationIcon(apps[position].packageName)
                } catch (e: Exception) {
                    null
                }
                icon?.setBounds(0, 0, iconSize, iconSize)
                tv.setCompoundDrawables(icon, null, null, null)
                tv.compoundDrawablePadding = pad
                return v
            }
        }
        AlertDialog.Builder(this)
            .setTitle("재시작할 앱을 고르세요")
            .setAdapter(adapter) { _, which ->
                prefs.addRestartApp(apps[which].packageName)
                renderRestartApps()
                if (!FloatingService.isRunning || !Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 재시작 버튼이 나타나요", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun setupEdgeToEdge() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false
        val header = findViewById<View>(R.id.header)
        val scroll = findViewById<View>(R.id.scroll)
        val headerTop = header.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, 0, bars.right, 0)
            header.setPadding(header.paddingLeft, headerTop + bars.top, header.paddingRight, header.paddingBottom)
            scroll.setPadding(0, 0, 0, bars.bottom)
            insets
        }
    }

    // ---------------- 설정 단계 ----------------

    private fun buildSteps() {
        val container = findViewById<LinearLayout>(R.id.steps_container)
        var n = 1

        stepApp = StepCard.inflate(container, n++, "배민커넥트 앱 선택")
        stepApp.setAction("앱 선택") { showAppPicker() }

        stepOverlay = StepCard.inflate(container, n++, "다른 앱 위에 표시 허용")
        stepOverlay.desc.text = "플로팅 버튼을 배민커넥트 화면 위에 띄우기 위해 필요해요."
        stepOverlay.setGuide(
            "① 아래 [권한 설정 열기]를 누르세요\n" +
                "② '배민리프레시'의 스위치(다른 앱 위에 표시 허용)를 켜세요\n" +
                "③ 뒤로 가기를 눌러 이 화면으로 돌아오세요"
        )
        stepOverlay.setAction("권한 설정 열기") {
            safeStart(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }

        stepAccessibility = StepCard.inflate(container, n++, "접근성 서비스 켜기")
        stepAccessibility.desc.text =
            "버튼을 누르면 배민커넥트의 '앱 정보 → 강제 중지'를 대신 눌러 앱을 종료하고 다시 실행해요. " +
                "이 기능에만 사용하며 개인정보를 읽거나 저장하지 않아요."
        stepAccessibility.setGuide(
            "① 아래 [접근성 설정 열기]를 누르세요\n" +
                "② '설치된 앱' (또는 '다운로드한 앱', '설치된 서비스') 메뉴로 들어가세요\n" +
                "③ '배민리프레시 (앱 재시작)'를 누르세요\n" +
                "④ 스위치를 켜고 '허용'을 누르세요\n" +
                "⑤ 뒤로 가기를 눌러 이 화면으로 돌아오세요\n\n" +
                "⚠ 스위치가 회색으로 눌리지 않거나 '제한된 설정' 안내가 뜨면\n" +
                "    → [켜지지 않을 때]를 눌러 따라 하세요"
        )
        stepAccessibility.setAction("접근성 설정 열기") {
            safeStart(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        stepAccessibility.setSecondary("켜지지 않을 때") { showRestrictedSettingsHelp() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            stepNotification = StepCard.inflate(container, n++, "알림 허용 (권장)").apply {
                desc.text = "플로팅 버튼이 꺼지지 않고 계속 떠 있도록 상단 알림을 표시해요. " +
                    "알림에서 버튼을 바로 끌 수도 있어요."
                setAction("알림 허용") {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }

        stepBattery = StepCard.inflate(container, n, "배터리 최적화 제외 (권장)")
        stepBattery.desc.text =
            "휴대폰이 절전을 위해 배민리프레시를 꺼버리면 버튼이 사라질 수 있어요."
        stepBattery.setGuide(
            "① 아래 [최적화 제외하기]를 누르고 '허용'을 선택하세요\n" +
                "② 삼성 갤럭시는 추가로:\n" +
                "    설정 → 애플리케이션 → 배민리프레시 → 배터리 → '제한 없음' 선택"
        )
        stepBattery.setAction("최적화 제외하기") { requestIgnoreBatteryOptimization() }
        stepBattery.setSecondary("앱 정보") { openOwnAppDetails() }
    }

    private fun refresh() {
        // 1. 앱 선택
        val pkg = prefs.targetPackage
        val label = pkg?.let { TargetApps.labelOf(this, it) }
        val appOk = label != null
        stepApp.setDone(appOk)
        stepApp.desc.text = when {
            appOk -> "선택된 앱: $label\n($pkg)"
            pkg != null -> "선택했던 앱이 삭제된 것 같아요. 다시 선택해 주세요."
            else -> "설치된 앱에서 배민커넥트를 자동으로 찾지 못했어요.\n" +
                "[앱 선택]을 눌러 목록에서 '배민커넥트'를 골라 주세요."
        }
        stepApp.action.text = if (appOk) "다른 앱 선택" else "앱 선택"

        // 2. 다른 앱 위에 표시
        val overlayOk = Settings.canDrawOverlays(this)
        stepOverlay.setDone(overlayOk)

        // 3. 접근성
        val accessibilityOk = RestartAccessibilityService.isEnabled(this)
        stepAccessibility.setDone(accessibilityOk)

        // 4. 알림
        stepNotification?.setDone(
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
            optional = true
        )

        // 5. 배터리
        val pm = getSystemService(PowerManager::class.java)
        stepBattery.setDone(pm.isIgnoringBatteryOptimizations(packageName), optional = true)

        val done = listOf(appOk, overlayOk, accessibilityOk).count { it }
        progressText.text = if (done == 3) "✓ 설정 완료"
        else "필수 설정 $done / 3 완료"

        applySetupVisibility()
        updateFloatingSwitch()
    }

    /** 완료된 단계는 숨기고, 아직 할 게 남은 단계만 보여 준다. */
    private fun applySetupVisibility() {
        val steps = listOfNotNull(stepApp, stepOverlay, stepAccessibility, stepNotification, stepBattery)
        val header = findViewById<TextView>(R.id.setup_header)
        val showButton = findViewById<MaterialButton>(R.id.show_setup_button)

        var anyVisible = false
        for (s in steps) {
            val show = forceShowSteps || !s.isDone
            s.root.visibility = if (show) View.VISIBLE else View.GONE
            if (show) anyVisible = true
        }
        header.visibility = if (anyVisible) View.VISIBLE else View.GONE

        // 완료돼서 숨긴 단계가 있으면, 다시 볼 수 있는 토글 버튼을 둔다.
        if (steps.any { it.isDone }) {
            showButton.visibility = View.VISIBLE
            showButton.text = if (forceShowSteps) "완료된 설정 접기" else "완료된 설정 보기"
            showButton.setOnClickListener {
                forceShowSteps = !forceShowSteps
                applySetupVisibility()
            }
        } else {
            showButton.visibility = View.GONE
        }
    }

    // ---------------- 플로팅 버튼 설정 ----------------

    private fun setupFloatingControls() {
        floatingSwitch.setOnCheckedChangeListener { _, checked ->
            if (updatingSwitch) return@setOnCheckedChangeListener
            if (checked) {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "먼저 2번 '다른 앱 위에 표시'를 허용해 주세요", Toast.LENGTH_LONG).show()
                    updateFloatingSwitch()
                    return@setOnCheckedChangeListener
                }
                prefs.floatingEnabled = true
                FloatingService.start(this)
            } else {
                prefs.floatingEnabled = false
                FloatingService.stop(this)
            }
            updateFloatingSwitch()
        }

        val sizeLabel = findViewById<TextView>(R.id.size_label)
        val sizeSeek = findViewById<SeekBar>(R.id.size_seek)
        sizeSeek.max = Prefs.MAX_SIZE_DP - Prefs.MIN_SIZE_DP
        sizeSeek.progress = prefs.buttonSizeDp - Prefs.MIN_SIZE_DP
        sizeLabel.text = sizeText(prefs.buttonSizeDp)
        sizeSeek.setOnSeekBarChangeListener(SeekListener { p ->
            val v = Prefs.MIN_SIZE_DP + p
            prefs.buttonSizeDp = v
            sizeLabel.text = sizeText(v)
        })
        val setSize = { v: Int ->
            prefs.buttonSizeDp = v
            sizeSeek.progress = v - Prefs.MIN_SIZE_DP
            sizeLabel.text = sizeText(v)
        }
        findViewById<MaterialButton>(R.id.size_small).setOnClickListener { setSize(Prefs.SIZE_SMALL_DP) }
        findViewById<MaterialButton>(R.id.size_normal).setOnClickListener { setSize(Prefs.DEFAULT_SIZE_DP) }
        findViewById<MaterialButton>(R.id.size_large).setOnClickListener { setSize(Prefs.SIZE_LARGE_DP) }

        val gapLabel = findViewById<TextView>(R.id.gap_label)
        val gapSeek = findViewById<SeekBar>(R.id.gap_seek)
        gapSeek.max = Prefs.MAX_GAP_DP
        gapSeek.progress = prefs.buttonGapDp
        gapLabel.text = gapText(prefs.buttonGapDp)
        gapSeek.setOnSeekBarChangeListener(SeekListener { p ->
            prefs.buttonGapDp = p
            gapLabel.text = gapText(p)
        })

        val alphaLabel = findViewById<TextView>(R.id.alpha_label)
        val alphaSeek = findViewById<SeekBar>(R.id.alpha_seek)
        alphaSeek.progress = prefs.buttonAlpha - Prefs.MIN_ALPHA
        alphaLabel.text = "버튼 불투명도: ${prefs.buttonAlpha}%"
        alphaSeek.setOnSeekBarChangeListener(SeekListener { p ->
            val v = Prefs.MIN_ALPHA + p
            prefs.buttonAlpha = v
            alphaLabel.text = "버튼 불투명도: $v%"
        })

        findViewById<MaterialButton>(R.id.reset_position_button).setOnClickListener {
            prefs.resetPosition()
            Toast.makeText(this, "버튼을 기본 위치(오른쪽)로 옮겼어요", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.test_button).setOnClickListener { testRestart() }

        val mainRestartSwitch = findViewById<MaterialSwitch>(R.id.main_restart_switch)
        mainRestartSwitch.isChecked = prefs.showMainRestart
        mainRestartSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.showMainRestart = checked
        }
    }

    private fun updateFloatingSwitch() {
        val on = prefs.floatingEnabled && Settings.canDrawOverlays(this)
        updatingSwitch = true
        floatingSwitch.isChecked = on
        updatingSwitch = false
        floatingStatus.text = if (on) "화면에 버튼이 떠 있어요. 끌어서 위치를 옮길 수 있어요"
        else "꺼져 있어요"
    }

    private fun testRestart() {
        val pkg = prefs.targetPackage
        if (pkg == null || TargetApps.labelOf(this, pkg) == null) {
            Toast.makeText(this, "먼저 1번에서 배민커넥트 앱을 선택해 주세요", Toast.LENGTH_LONG).show()
            return
        }
        val service = RestartAccessibilityService.instance
        if (service == null) {
            Toast.makeText(this, "먼저 3번 접근성 서비스를 켜 주세요", Toast.LENGTH_LONG).show()
            return
        }
        val started = service.restart(pkg) { result ->
            val msg = when (result) {
                RestartAccessibilityService.Result.RESTARTED -> "배민커넥트를 재시작했어요"
                RestartAccessibilityService.Result.NOT_RUNNING_LAUNCHED -> "배민커넥트를 실행했어요"
                RestartAccessibilityService.Result.TIMEOUT_LAUNCHED -> "강제 중지 버튼을 찾지 못해 실행만 했어요"
                RestartAccessibilityService.Result.FAILED -> "배민커넥트를 실행하지 못했어요"
            }
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
        if (!started) {
            Toast.makeText(this, "재시작이 이미 진행 중이에요", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------- 대화상자 ----------------

    private fun showWelcome() {
        AlertDialog.Builder(this)
            .setTitle("배민리프레시에 오신 걸 환영해요 👋")
            .setMessage(
                "배민커넥트가 멈추거나 콜이 안 뜰 때, 화면의 동그란 버튼만 누르면 " +
                    "배민커넥트를 완전히 껐다가 다시 켜 줘요.\n\n" +
                    "처음 한 번만 화면의 1~3번 필수 설정을 순서대로 해 주세요. " +
                    "각 단계에 따라 하는 방법이 적혀 있어요.\n\n" +
                    "버튼을 누르면 잠깐 '앱 정보' 화면이 보였다가 사라지는데, 정상 동작이에요."
            )
            .setPositiveButton("시작하기") { _, _ -> prefs.welcomeShown = true }
            .setCancelable(false)
            .show()
    }

    private fun showRestrictedSettingsHelp() {
        AlertDialog.Builder(this)
            .setTitle("접근성이 켜지지 않을 때")
            .setMessage(
                "Play 스토어가 아닌 곳에서 설치한 앱은 안드로이드 보안 정책 때문에 " +
                    "'제한된 설정'으로 막혀 있을 수 있어요. 아래처럼 풀어 주세요.\n\n" +
                    "① 먼저 접근성 설정에서 '배민리프레시'를 한 번 켜 보세요 " +
                    "('제한된 설정' 안내가 뜨면 확인을 누르세요)\n" +
                    "② 아래 [앱 정보 열기]를 누르세요\n" +
                    "③ 오른쪽 위 ⋮ (점 세 개) 메뉴를 누르세요\n" +
                    "④ '제한된 설정 허용'을 누르고 잠금 해제(지문/PIN)를 하세요\n" +
                    "⑤ 다시 [접근성 설정 열기]로 가서 스위치를 켜세요\n\n" +
                    "※ 접근성이 켜져 있는데도 동작하지 않으면 스위치를 껐다 다시 켜 보세요."
            )
            .setPositiveButton("앱 정보 열기") { _, _ -> openOwnAppDetails() }
            .setNeutralButton("접근성 설정 열기") { _, _ ->
                safeStart(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun showAppPicker() {
        val apps = TargetApps.launchableApps(this)
        if (apps.isEmpty()) {
            Toast.makeText(this, "설치된 앱 목록을 불러오지 못했어요", Toast.LENGTH_SHORT).show()
            return
        }
        val items = apps.map {
            val star = if (TargetApps.isBaeminConnectLike(it)) "★ " else ""
            "$star${it.label}\n${it.packageName}"
        }.toTypedArray()
        val current = apps.indexOfFirst { it.packageName == prefs.targetPackage }
        AlertDialog.Builder(this)
            .setTitle("재시작할 앱을 고르세요 (배민커넥트)")
            .setSingleChoiceItems(items, current) { dialog, which ->
                prefs.targetPackage = apps[which].packageName
                dialog.dismiss()
                refresh()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    // ---------------- 설정 화면 열기 ----------------

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimization() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "이미 최적화에서 제외되어 있어요", Toast.LENGTH_SHORT).show()
            return
        }
        if (!safeStart(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
                showError = false
            )
        ) {
            safeStart(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun openNotificationSettings() {
        safeStart(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        )
    }

    private fun openOwnAppDetails() {
        safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun safeStart(intent: Intent, showError: Boolean = true): Boolean = try {
        startActivity(intent)
        true
    } catch (e: Exception) {
        if (showError) Toast.makeText(this, "설정 화면을 열 수 없어요. 직접 설정 앱에서 찾아 주세요", Toast.LENGTH_LONG).show()
        false
    }

    // ---------------- 보조 클래스 ----------------

    private class SeekListener(val onChange: (Int) -> Unit) : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onChange(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }

    private class StepCard(val root: View) {
        val number: TextView = root.findViewById(R.id.step_number)
        val title: TextView = root.findViewById(R.id.step_title)
        val status: TextView = root.findViewById(R.id.step_status)
        val desc: TextView = root.findViewById(R.id.step_desc)
        val guide: TextView = root.findViewById(R.id.step_guide)
        val action: MaterialButton = root.findViewById(R.id.step_action)
        val secondary: MaterialButton = root.findViewById(R.id.step_secondary)
        var isDone = false
            private set

        fun setAction(text: String, onClick: () -> Unit) {
            action.text = text
            action.setOnClickListener { onClick() }
        }

        fun setSecondary(text: String, onClick: () -> Unit) {
            secondary.text = text
            secondary.visibility = View.VISIBLE
            secondary.setOnClickListener { onClick() }
        }

        fun setGuide(text: String) {
            guide.text = text
            guide.visibility = View.VISIBLE
        }

        fun setDone(done: Boolean, optional: Boolean = false) {
            isDone = done
            val ctx = root.context
            status.text = when {
                done -> "완료"
                optional -> "권장"
                else -> "필요"
            }
            val color = when {
                done -> R.color.ok
                else -> R.color.warn
            }
            status.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, color))
            number.text = if (done) "✓" else number.tag as String
            number.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, if (done) R.color.ok else R.color.mint)
            )
            // 완료된 단계는 안내를 접어서 화면을 간단하게
            if (guide.text.isNotEmpty()) guide.visibility = if (done) View.GONE else View.VISIBLE
        }

        companion object {
            fun inflate(parent: LinearLayout, n: Int, title: String): StepCard {
                val v = LayoutInflater.from(parent.context).inflate(R.layout.item_step, parent, false)
                parent.addView(v)
                return StepCard(v).apply {
                    number.tag = n.toString()
                    number.text = n.toString()
                    this.title.text = title
                }
            }
        }
    }

    companion object {
        private const val SF_ADD = "sf:<add>"
        private val HELP_TEXT = """
            • 버튼을 눌렀는데 '앱 정보' 화면에서 멈춰요
              → 접근성 스위치를 껐다가 다시 켜 주세요. 휴대폰을 재부팅한 뒤에도 가끔 필요해요.

            • 플로팅 버튼이 사라졌어요
              → 이 앱을 열고 '플로팅 버튼 표시'를 다시 켜 주세요. 자주 사라지면 5번 배터리 설정을 해 주세요.

            • 버튼이 너무 크거나 화면을 가려요
              → 위에서 버튼 크기와 불투명도를 조절하거나, 버튼을 끌어서 구석으로 옮겨 주세요.

            • 다른 앱이 재시작돼요
              → 1번에서 '배민커넥트'를 정확히 골랐는지 확인해 주세요.

            • 재시작 후 배민커넥트에서 다시 '운행 시작'이 필요할 수 있어요. 앱을 완전히 껐다 켜는 것과 같아요.
        """.trimIndent()
    }

    /** 지금 떠 있는 버튼 중 폴더에 안 들어간 것들을 골라 폴더를 만든다. */
    /** 지금 켜져 있는 플로팅 버튼들 (키 to 이름) — 폴더 만들기·고정·워터 모드 목록에 같이 쓴다 */
    private fun buttonItems(): List<Pair<String, String>> {
        val items = mutableListOf<Pair<String, String>>() // 키 to 이름
        if (prefs.showMainRestart) items += "main" to "배민리프레시 재시작(기본 버튼)"
        for (a in prefs.getRestartApps()) {
            items += "rapp:${a.packageName}" to "재시작: ${TargetApps.labelOf(this, a.packageName) ?: a.packageName}"
        }
        for (s in prefs.getStickers()) {
            items += "sticker:${s.packageName}" to "스티커: ${TargetApps.labelOfId(this, s.packageName) ?: s.packageName}"
        }
        if (prefs.captureButtonEnabled) items += "capture" to "화면 캡쳐"
        if (prefs.voiceButtonEnabled) items += "voice" to "음성 입력"
        if (prefs.optimizeEnabled) items += "optimize" to "폰 최적화"
        if (prefs.replyEnabled) items += "reply" to "💬 답변 추천"
        if (prefs.screenRecEnabled) items += "screenrec" to "⏺ 화면 녹화"
        if (prefs.pasteButtonEnabled) items += "paste" to "📋 붙여넣기"
        if (prefs.selectAllEnabled) items += "selectall" to "☑ 전체선택"
        if (prefs.textMenuEnabled) items += "textmenu" to "⋯ 글자 메뉴 열기"
        if (prefs.shopEnabled) items += "shop" to "🍽 매장 찍어 올리기"
        if (prefs.volumeButtonsEnabled) {
            items += "volup" to "🔊 볼륨 +"
            items += "voldown" to "🔉 볼륨 −"
        }
        if (prefs.diaryEnabled) {
            items += DiaryLink.KIND_DIARY to "📖 일기 쓰기"
            items += DiaryLink.KIND_IDEA to "💡 아이디어 쓰기"
        }
        if (Features.PEE && prefs.peeTrackerEnabled) items += "pee" to "워터 타이머"
        return items
    }

    /** 길게 눌러도 지워지지 않는 버튼 고르기 (길게 눌러 지우는 버튼만 목록에 나옴) */
    private fun showLockPicker() {
        val noDelete = setOf("main", "pee", DiaryLink.KIND_DIARY, DiaryLink.KIND_IDEA)
        val items = buttonItems().filter { it.first !in noDelete }
        showKeyPicker(
            "🔒 길게 눌러도 안 지워질 버튼", items, prefs.lockedKeys,
            "지울 수 있는 버튼이 없어요"
        ) { prefs.lockedKeys = it; updateKeyPickerSummary() }
    }

    /** 워터 모드에도 보일 버튼 고르기 (물방울 버튼은 항상 보임) */
    private fun showWaterPicker() {
        val items = buttonItems().filter { it.first != "pee" }
        showKeyPicker(
            "💧 워터 모드에도 보일 버튼", items, prefs.waterKeys,
            "고를 수 있는 버튼이 없어요"
        ) { prefs.waterKeys = it; updateKeyPickerSummary() }
    }

    /** 체크 목록 창. 목록에 없는(지금 꺼진) 버튼의 선택은 그대로 남겨 둔다. */
    private fun showKeyPicker(
        title: String, items: List<Pair<String, String>>, current: Set<String>,
        emptyMsg: String, onSave: (Set<String>) -> Unit
    ) {
        if (items.isEmpty()) {
            Toast.makeText(this, emptyMsg, Toast.LENGTH_SHORT).show()
            return
        }
        val checked = BooleanArray(items.size) { items[it].first in current }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMultiChoiceItems(items.map { it.second }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("저장") { _, _ ->
                val shownKeys = items.map { it.first }.toSet()
                val sel = items.filterIndexed { i, _ -> checked[i] }.map { it.first }.toSet()
                onSave(current.filter { it !in shownKeys }.toSet() + sel)
                Toast.makeText(this, "저장했어요", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun updateKeyPickerSummary() {
        val names = buttonItems().toMap()
        fun summary(keys: Set<String>): String {
            val list = keys.mapNotNull { names[it] }
            return if (list.isEmpty()) "없음" else list.joinToString(", ")
        }
        findViewById<TextView>(R.id.lock_summary)?.text = "지금 고정: " + summary(prefs.lockedKeys)
        findViewById<TextView>(R.id.water_keys_summary)?.text = "워터 모드에도 보임: " + summary(prefs.waterKeys)
    }

    private fun showFolderCreator() {
        val inFolder = prefs.getFolders().flatMap { it.members }.toSet()
        val avail = buttonItems().filter { it.first !in inFolder }
        if (avail.size < 2) {
            Toast.makeText(this, "폴더에 넣을 수 있는 버튼이 2개 이상 있어야 해요", Toast.LENGTH_SHORT).show()
            return
        }
        val checked = BooleanArray(avail.size)
        AlertDialog.Builder(this)
            .setTitle("폴더에 넣을 버튼을 고르세요 (2개 이상)")
            .setMultiChoiceItems(avail.map { it.second }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("만들기") { _, _ ->
                val sel = avail.filterIndexed { i, _ -> checked[i] }.map { it.first }
                if (sel.size < 2) {
                    Toast.makeText(this, "2개 이상 골라 주세요", Toast.LENGTH_SHORT).show()
                } else {
                    prefs.addFolder(sel)
                    val msg = if (FloatingService.isRunning) "폴더를 만들었어요" else "폴더를 만들었어요. 위에서 '플로팅 버튼 표시'를 켜면 나타나요"
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun setupKakaoDismiss() {
        val sw = findViewById<MaterialSwitch>(R.id.kakao_switch)
        sw.isChecked = prefs.kakaoDismissEnabled
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.kakaoDismissEnabled = checked
            if (checked) {
                if (kakaoPackageOrDetect() == null) {
                    Toast.makeText(this, "카카오 T 픽커 앱을 못 찾았어요. 아래에서 앱을 골라 주세요", Toast.LENGTH_LONG).show()
                    showKakaoAppPicker()
                } else if (RestartAccessibilityService.instance == null) {
                    Toast.makeText(this, "접근성에서 '배민리프레시'를 켜야 동작해요", Toast.LENGTH_LONG).show()
                }
            }
        }
        val label = findViewById<TextView>(R.id.kakao_seconds_label)
        val seek = findViewById<SeekBar>(R.id.kakao_seconds_seek)
        seek.progress = prefs.kakaoDismissSeconds.coerceIn(1, 10) - 1
        label.text = "알림 뜨고 ${prefs.kakaoDismissSeconds}초 뒤에 닫기"
        seek.setOnSeekBarChangeListener(SeekListener { p ->
            prefs.kakaoDismissSeconds = p + 1
            label.text = "알림 뜨고 ${p + 1}초 뒤에 닫기"
        })
        findViewById<MaterialButton>(R.id.kakao_app_button).setOnClickListener { showKakaoAppPicker() }
        updateKakaoAppButton()
    }

    // ---------------- 폰 최적화 (실험실) ----------------

    private val optimizerListener = object : PhoneOptimizer.Listener {
        override fun onProgress(done: Int, total: Int) = refreshOptimizer()
        override fun onFinished() = refreshOptimizer()
    }

    // ---------------- 화면 녹화 (실험실) ----------------

    /** 캡쳐·화면 녹화 저장 화질 (저용량 / 보통 / 고화질) */
    private fun setupMediaQuality() {
        val group = findViewById<android.widget.RadioGroup>(R.id.media_quality_group)
        group.check(
            when (prefs.mediaQuality) {
                Prefs.QUALITY_HIGH -> R.id.media_quality_high
                Prefs.QUALITY_MID -> R.id.media_quality_mid
                else -> R.id.media_quality_low
            }
        )
        group.setOnCheckedChangeListener { _, id ->
            prefs.mediaQuality = when (id) {
                R.id.media_quality_high -> Prefs.QUALITY_HIGH
                R.id.media_quality_mid -> Prefs.QUALITY_MID
                else -> Prefs.QUALITY_LOW
            }
        }
    }

    private fun setupTextButtons() {
        fun bind(id: Int, get: () -> Boolean, set: (Boolean) -> Unit, what: String) {
            val sw = findViewById<MaterialSwitch>(id)
            sw.isChecked = get()
            sw.setOnCheckedChangeListener { _, checked ->
                set(checked)
                if (checked) {
                    val msg = when {
                        RestartAccessibilityService.instance == null -> "접근성에서 '배민리프레시'를 켜야 동작해요"
                        !FloatingService.isRunning -> "위에서 '플로팅 버튼 표시'를 켜면 $what 버튼이 나타나요"
                        else -> null
                    }
                    msg?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
                }
            }
        }
        bind(R.id.selectall_switch, { prefs.selectAllEnabled }, { prefs.selectAllEnabled = it }, "☑")
        bind(R.id.textmenu_switch, { prefs.textMenuEnabled }, { prefs.textMenuEnabled = it }, "⋯")
    }

    private fun setupShopButton() {
        val sw = findViewById<MaterialSwitch>(R.id.shop_switch)
        sw.isChecked = prefs.shopEnabled
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.shopEnabled = checked
            if (checked) {
                val msg = when {
                    runCatching { packageManager.getPackageInfo("com.todaydone.app", 0) }.isFailure -> "'오늘한일' 앱을 먼저 설치해 주세요"
                    !FloatingService.isRunning -> "위에서 '플로팅 버튼 표시'를 켜면 🍽 버튼이 나타나요"
                    else -> null
                }
                msg?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun setupPasteButton() {
        val sw = findViewById<MaterialSwitch>(R.id.paste_switch)
        sw.isChecked = prefs.pasteButtonEnabled
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.pasteButtonEnabled = checked
            if (checked) {
                val msg = when {
                    RestartAccessibilityService.instance == null -> "접근성에서 '배민리프레시'를 켜야 붙여넣기가 돼요"
                    !FloatingService.isRunning -> "위에서 '플로팅 버튼 표시'를 켜면 📋 버튼이 나타나요"
                    else -> null
                }
                msg?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun setupVolumeButtons() {
        val sw = findViewById<MaterialSwitch>(R.id.volume_switch)
        sw.isChecked = prefs.volumeButtonsEnabled
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.volumeButtonsEnabled = checked
            if (checked && !FloatingService.isRunning) {
                Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 + / − 버튼이 나타나요", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setupScreenRec() {
        val sw = findViewById<MaterialSwitch>(R.id.screenrec_switch)
        sw.isChecked = prefs.screenRecEnabled
        sw.setOnCheckedChangeListener { _, checked ->
            if (checked && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                Toast.makeText(this, "화면 녹화는 안드로이드 10 이상에서 돼요", Toast.LENGTH_LONG).show()
                sw.isChecked = false
                return@setOnCheckedChangeListener
            }
            prefs.screenRecEnabled = checked
            if (checked && !FloatingService.isRunning) {
                Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 ⏺버튼이 나타나요", Toast.LENGTH_LONG).show()
            }
        }
        val internal = findViewById<MaterialSwitch>(R.id.screenrec_internal_switch)
        internal.isChecked = prefs.screenRecInternal
        internal.setOnCheckedChangeListener { _, checked ->
            prefs.screenRecInternal = checked
            if (checked && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
        val mic = findViewById<MaterialSwitch>(R.id.screenrec_mic_switch)
        mic.isChecked = prefs.screenRecMic
        mic.setOnCheckedChangeListener { _, checked ->
            prefs.screenRecMic = checked
            if (checked && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
        val stop = findViewById<MaterialSwitch>(R.id.screenrec_stop_switch)
        stop.isChecked = prefs.screenRecStopButton
        stop.setOnCheckedChangeListener { _, checked -> prefs.screenRecStopButton = checked }
    }

    // ---------------- 배민커넥트 꺼짐 방지 (실험실) ----------------

    private fun setupKeepAlive() {
        val sw = findViewById<MaterialSwitch>(R.id.keep_switch)
        sw.isChecked = prefs.keepAliveEnabled
        sw.setOnCheckedChangeListener { _, checked ->
            if (checked == prefs.keepAliveEnabled) return@setOnCheckedChangeListener // 화면 새로 고칠 때
            prefs.keepAliveEnabled = checked
            if (checked && !FloatingService.isRunning) {
                Toast.makeText(this, "위에서 '플로팅 버튼 표시'가 켜져 있어야 지켜볼 수 있어요", Toast.LENGTH_LONG).show()
            }
            refreshKeepAlive()
        }
        val ret = findViewById<MaterialSwitch>(R.id.keep_return_switch)
        ret.isChecked = prefs.keepAliveReturn
        ret.setOnCheckedChangeListener { _, checked -> prefs.keepAliveReturn = checked }

        // A: 배민커넥트 배터리 설정 (앱 정보 → 배터리 → '제한 없음')
        findViewById<MaterialButton>(R.id.keep_battery_button).setOnClickListener {
            val pkg = prefs.targetPackage
            if (pkg == null) {
                Toast.makeText(this, "먼저 위에서 배민커넥트 앱을 골라 주세요", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Toast.makeText(this, "'배터리' → '제한 없음'을 골라 주세요", Toast.LENGTH_LONG).show()
            safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)))
        }
        // A: 삼성 '절전 예외 앱' (안 열리면 배터리 최적화 목록)
        findViewById<MaterialButton>(R.id.keep_samsung_button).setOnClickListener {
            Toast.makeText(this, "'백그라운드 사용 제한' → '절전 예외 앱'에 배민커넥트를 넣고, '사용하지 않는 앱을 절전 상태로 전환'은 꺼 주세요", Toast.LENGTH_LONG).show()
            val samsung = listOf(
                android.content.ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                android.content.ComponentName("com.samsung.android.sm_cn", "com.samsung.android.sm.battery.ui.BatteryActivity"),
            )
            val opened = samsung.any { cn ->
                safeStart(Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), showError = false)
            }
            if (!opened && !safeStart(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), showError = false)) {
                safeStart(Intent(Settings.ACTION_SETTINGS))
            }
        }
        findViewById<MaterialButton>(R.id.keep_log_button).setOnClickListener {
            val text = KeepAlive.logText(this)
            AlertDialog.Builder(this)
                .setTitle("배민커넥트 꺼짐 기록")
                .setMessage(text)
                .setPositiveButton("닫기", null)
                .setNeutralButton("복사") { _, _ ->
                    val cm = getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("keepalive log", text))
                    Toast.makeText(this, "복사했어요", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("지우기") { _, _ ->
                    prefs.keepAliveLog = "[]"
                    refreshKeepAlive()
                }
                .show()
        }
        findViewById<MaterialButton>(R.id.keep_usage_button).setOnClickListener {
            val withPkg = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))
            if (!safeStart(withPkg, showError = false)) safeStart(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        refreshKeepAlive()
    }

    private fun refreshKeepAlive() {
        val status = findViewById<TextView>(R.id.keep_status) ?: return
        // 워터 모드를 켜고 끄면 꺼짐 방지도 같이 바뀌므로 스위치를 맞춘다
        findViewById<MaterialSwitch>(R.id.keep_switch)?.let { if (it.isChecked != prefs.keepAliveEnabled) it.isChecked = prefs.keepAliveEnabled }
        val pkg = prefs.targetPackage
        val pm = getSystemService(PowerManager::class.java)
        val lines = ArrayList<String>()
        if (pkg == null) {
            lines += "⚠️ 배민커넥트 앱이 선택되지 않았어요."
        } else {
            lines += if (KeepAlive.isTargetBatteryFree(this, pkg)) "✅ 배민커넥트: 배터리 최적화에서 빠져 있어요"
            else "⚠️ 배민커넥트: 배터리 최적화 대상이에요 → 아래 '배민커넥트 배터리 설정'에서 '제한 없음'으로"
        }
        lines += if (pm.isIgnoringBatteryOptimizations(packageName)) "✅ 배민리프레시: 배터리 최적화에서 빠져 있어요"
        else "⚠️ 배민리프레시도 배터리 최적화에서 빼 주세요 (위 '배터리 최적화 제외')"
        if (prefs.keepAliveEnabled) {
            lines += if (PhoneOptimizer.isUsageAccessGranted(this)) "✅ 사용 기록 접근 허용됨"
            else "⚠️ 사용 기록 접근을 허용해야 꺼짐을 잘 알아채요 (강제 중지만 알아챔)"
            lines += if (RestartAccessibilityService.instance != null) "✅ 접근성 켜짐 (다시 켠 뒤 보던 앱으로 돌아감)"
            else "⚠️ 접근성이 꺼져 있어 다시 켠 뒤 보던 앱으로 못 돌아가요"
            val last = prefs.keepAliveLastRelaunch
            if (last > 0) {
                lines += "🔁 마지막으로 다시 켠 때: " +
                    java.text.SimpleDateFormat("M월 d일 HH:mm", java.util.Locale.KOREA).format(java.util.Date(last))
            }
        }
        if (Features.PEE) lines += "💧 워터 모드를 켜면(배달 끝) 꺼지고, 끄면(배달 중) 켜져요"
        lines += KeepAlive.logSummary(this)
        status.text = lines.joinToString("\n")
    }

    private fun refreshReplyDebug() {
        val dbg = findViewById<TextView>(R.id.reply_debug)
        val last = prefs.replyLastDebug
        dbg.visibility = if (last.isEmpty()) View.GONE else View.VISIBLE
        dbg.text = "🔎 지난번 실패 기록 (길게 누르면 복사):\n$last"
    }

    private fun setupReply() {
        val sw = findViewById<MaterialSwitch>(R.id.reply_switch)
        val status = findViewById<TextView>(R.id.reply_status)
        val pw = findViewById<android.widget.EditText>(R.id.reply_pw)
        sw.isChecked = prefs.replyEnabled
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.replyEnabled = checked
            if (checked && !FloatingService.isRunning) {
                Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 💬버튼이 나타나요", Toast.LENGTH_LONG).show()
            }
        }
        // 저장된(또는 방금 입력한) 비밀번호로 키가 풀리는지 확인해서 상태를 보여 준다
        fun check(password: String, save: Boolean) {
            if (!ReplyAi.hasBundledKeys()) {
                status.text = "이 빌드에는 API 키가 들어 있지 않아요. GitHub Secret에 GEMINI_API_KEYS 와 GEMINI_KEYS_PASSWORD 를 등록한 뒤 새로 빌드된 앱을 설치해 주세요."
                return
            }
            if (password.isEmpty()) {
                status.text = "🔒 비밀번호를 한 번 입력해 주세요."
                return
            }
            status.text = "확인하는 중…"
            Thread {
                val keys = ReplyAi.unlock(password)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (keys == null) {
                        status.text = "❌ 비밀번호가 맞지 않아요."
                    } else {
                        if (save) {
                            prefs.replyPassword = password
                            pw.setText("")
                        }
                        status.text = "✅ 준비됐어요 (API 키 ${keys.size}개, 모델 ${ReplyAi.MODELS.size}개를 순서대로 사용)"
                    }
                }
            }.start()
        }
        findViewById<MaterialButton>(R.id.reply_pw_btn).setOnClickListener { check(pw.text.toString().trim(), save = true) }
        check(prefs.replyPassword, save = false)
        refreshReplyDebug()
        findViewById<TextView>(R.id.reply_debug).setOnLongClickListener {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm.setPrimaryClip(android.content.ClipData.newPlainText("reply debug", prefs.replyLastDebug))
            Toast.makeText(this, "복사했어요", Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun setupDiary() {
        val sw = findViewById<MaterialSwitch>(R.id.diary_switch)
        sw.isChecked = prefs.diaryEnabled
        sw.setOnCheckedChangeListener { _, checked ->
            if (checked && !DiaryLink.isInstalled(this)) {
                Toast.makeText(this, "일기장 앱이 설치되어 있지 않아요. 먼저 일기장 앱을 설치해 주세요", Toast.LENGTH_LONG).show()
                sw.isChecked = false
                return@setOnCheckedChangeListener
            }
            prefs.diaryEnabled = checked
            if (checked && !FloatingService.isRunning) {
                Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 📖 · 💡 버튼이 나타나요", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setupOptimizer() {
        val sw = findViewById<MaterialSwitch>(R.id.opt_switch)
        sw.isChecked = prefs.optimizeEnabled
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.optimizeEnabled = checked
            if (checked && !FloatingService.isRunning) {
                Toast.makeText(this, "위에서 '플로팅 버튼 표시'를 켜면 ⚡버튼이 나타나요", Toast.LENGTH_LONG).show()
            }
        }
        val deep = findViewById<MaterialSwitch>(R.id.opt_deep_switch)
        deep.isChecked = prefs.optimizeDeep
        deep.setOnCheckedChangeListener { _, checked ->
            prefs.optimizeDeep = checked
            if (checked && RestartAccessibilityService.instance == null) {
                Toast.makeText(this, "접근성에서 '배민리프레시'를 켜야 깊게 정리해요", Toast.LENGTH_LONG).show()
            }
        }
        val notif = findViewById<MaterialSwitch>(R.id.opt_notif_switch)
        notif.isChecked = prefs.optimizeClearNotif
        notif.setOnCheckedChangeListener { _, checked -> prefs.optimizeClearNotif = checked }

        findViewById<MaterialButton>(R.id.opt_run_button).setOnClickListener {
            if (PhoneOptimizer.running) {
                PhoneOptimizer.cancel()
                return@setOnClickListener
            }
            if (prefs.optimizeDeep && RestartAccessibilityService.instance == null) {
                Toast.makeText(this, "접근성을 켜면 깊게 정리해요. 지금은 가볍게만 정리할게요", Toast.LENGTH_LONG).show()
            }
            PhoneOptimizer.start(this, prefs.optimizeDeep)
            refreshOptimizer()
        }
        findViewById<MaterialButton>(R.id.opt_reboot_button).setOnClickListener {
            val svc = RestartAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "접근성에서 '배민리프레시'를 켜 주세요", Toast.LENGTH_LONG).show()
            } else {
                svc.openPowerMenu()
            }
        }
        findViewById<MaterialButton>(R.id.opt_clear_notif_button).setOnClickListener {
            PhoneOptimizer.clearNotificationsOnly(this)
        }
        findViewById<MaterialButton>(R.id.opt_usage_button).setOnClickListener {
            val withPkg = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))
            if (!safeStart(withPkg, showError = false)) safeStart(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        findViewById<MaterialButton>(R.id.opt_protect_button).setOnClickListener { showProtectEditor() }
    }

    private fun refreshOptimizer() {
        if (isFinishing) return
        findViewById<TextView>(R.id.opt_status).text = PhoneOptimizer.statusText(this)
        findViewById<MaterialButton>(R.id.opt_run_button).text =
            if (PhoneOptimizer.running) {
                if (PhoneOptimizer.totalCount > 0) "멈추기 (${PhoneOptimizer.doneCount}/${PhoneOptimizer.totalCount})" else "멈추기"
            } else "지금 최적화"
        val usageOk = PhoneOptimizer.isUsageAccessGranted(this)
        findViewById<MaterialButton>(R.id.opt_usage_button).text =
            if (usageOk) "사용 기록 접근: 켜짐 ✓ (최근 쓴 앱만 골라요)" else "사용 기록 접근 허용 (최근 쓴 앱만 골라 더 빨라져요)"
    }

    /** 보호할 앱을 고른다. 기본 보호 앱에서 더하거나 빼면 그 차이만 저장한다. */
    private fun showProtectEditor() {
        val defaults = PhoneOptimizer.keywordDefaults(this)
        val effective = PhoneOptimizer.effectiveProtected(this)
        val apps = TargetApps.launchableApps(this)
            .sortedWith(compareByDescending<AppEntry> { it.packageName in effective }.thenBy { it.label })
        val checked = BooleanArray(apps.size) { apps[it].packageName in effective }
        AlertDialog.Builder(this)
            .setTitle("정리하지 않을 앱 (체크 = 보호)")
            .setMultiChoiceItems(apps.map { it.label }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("저장") { _, _ ->
                val shown = apps.map { it.packageName }.toSet()
                val add = prefs.optProtectAdd.filterNot { it in shown }.toMutableSet()
                val remove = prefs.optProtectRemove.filterNot { it in shown }.toMutableSet()
                apps.forEachIndexed { i, a ->
                    val inDefault = a.packageName in defaults
                    if (checked[i] && !inDefault) add += a.packageName
                    if (!checked[i] && inDefault) remove += a.packageName
                }
                prefs.optProtectAdd = add
                prefs.optProtectRemove = remove
                Toast.makeText(this, "보호 목록을 저장했어요", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun setupCallBoost() {
        val sw = findViewById<MaterialSwitch>(R.id.call_boost_switch)
        sw.isChecked = prefs.callBoostEnabled
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.callBoostEnabled = checked
            RestartAccessibilityService.instance?.callVolume?.applyNow()
            if (checked && RestartAccessibilityService.instance == null) {
                Toast.makeText(this, "접근성에서 '배민리프레시'를 켜야 동작해요", Toast.LENGTH_LONG).show()
            }
        }
        val label = findViewById<TextView>(R.id.call_volume_label)
        val seek = findViewById<SeekBar>(R.id.call_volume_seek)
        seek.max = 100
        seek.progress = prefs.callBoostLevel
        label.text = "증폭 세기: ${prefs.callBoostLevel}"
        seek.setOnSeekBarChangeListener(SeekListener { p ->
            prefs.callBoostLevel = p
            label.text = "증폭 세기: $p"
            RestartAccessibilityService.instance?.callVolume?.applyNow()
        })
        val dbg = findViewById<TextView>(R.id.call_boost_debug)
        dbg.setOnLongClickListener {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm.setPrimaryClip(android.content.ClipData.newPlainText("call boost", prefs.callBoostDebug))
            Toast.makeText(this, "복사했어요", Toast.LENGTH_SHORT).show()
            true
        }
        refreshCallBoostDebug()
    }

    private fun refreshCallBoostDebug() {
        val dbg = findViewById<TextView>(R.id.call_boost_debug) ?: return
        val last = prefs.callBoostDebug
        dbg.visibility = if (last.isEmpty()) View.GONE else View.VISIBLE
        dbg.text = "🔎 지난 통화에서 '추가 음량' 버튼을 못 찾았어요. 통화 화면에서 본 버튼 (길게 누르면 복사):\n$last"
    }

    private fun kakaoPackageOrDetect(): String? =
        prefs.kakaoPackage ?: TargetApps.detectKakaoQuick(this)?.packageName

    private fun updateKakaoAppButton() {
        val pkg = kakaoPackageOrDetect()
        val name = pkg?.let { TargetApps.labelOf(this, it) }
        findViewById<MaterialButton>(R.id.kakao_app_button).text =
            if (name != null) "대상 앱: $name (바꾸기)" else "대상 앱 고르기 (카카오 T 픽커)"
    }

    private fun showKakaoAppPicker() {
        val apps = TargetApps.launchableApps(this)
            .sortedByDescending { TargetApps.kakaoScore(it) }
        if (apps.isEmpty()) return
        val items = apps.map {
            val star = if (TargetApps.kakaoScore(it) > 0) "★ " else ""
            "$star${it.label}\n${it.packageName}"
        }.toTypedArray()
        val current = apps.indexOfFirst { it.packageName == kakaoPackageOrDetect() }
        AlertDialog.Builder(this)
            .setTitle("카카오 T 픽커 앱을 고르세요")
            .setSingleChoiceItems(items, current) { dialog, which ->
                prefs.kakaoPackage = apps[which].packageName
                dialog.dismiss()
                updateKakaoAppButton()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun gapText(v: Int): String =
        if (v == 0) "아이콘 사이 간격: 0 (딱 붙임)" else "아이콘 사이 간격: $v"

    private fun sizeText(v: Int): String = when (v) {
        Prefs.SIZE_SMALL_DP -> "아이콘 크기: $v (작게)"
        Prefs.DEFAULT_SIZE_DP -> "아이콘 크기: $v (보통)"
        Prefs.SIZE_LARGE_DP -> "아이콘 크기: $v (크게)"
        else -> "아이콘 크기: $v"
    }
}
