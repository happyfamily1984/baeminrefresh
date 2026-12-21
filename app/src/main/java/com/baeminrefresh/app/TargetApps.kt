package com.baeminrefresh.app

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import android.os.UserManager

data class AppEntry(val label: String, val packageName: String)

object TargetApps {

    // ---------------- 멀티 프로필(업무 프로필 등) 앱 ----------------
    // 스티커에는 앱 아이디를 "패키지" 로 저장한다. 다른 프로필의 앱은 "패키지@프로필번호"
    // (UserManager 가 주는 프로필 고유 번호)로 저장해서 구분한다. 폴더 키도 "sticker:패키지@번호".

    fun isOtherProfile(id: String): Boolean = '@' in id && !isClone(id) && !isSecureFolder(id)

    // ---------------- 삼성 보안 폴더 앱 ----------------
    // 보안 폴더 안의 앱은 다른 앱에게 목록이 보이지 않고 직접 실행도 못 한다.
    // 그래서 스티커에는 "sf:<앱 이름>" 만 저장하고, 누르면 보안 폴더를 연 뒤
    // 접근성으로 그 이름의 아이콘을 찾아 눌러 준다(RestartAccessibilityService.openSecureFolderApp).
    const val SF_PKG = "com.samsung.knox.securefolder"
    fun isSecureFolder(id: String): Boolean = id.startsWith("sf:")
    fun secureFolderName(id: String): String = id.removePrefix("sf:")
    fun secureFolderInstalled(ctx: Context): Boolean =
        runCatching { ctx.packageManager.getApplicationInfo(SF_PKG, 0); true }.getOrDefault(false)

    /** 보안 폴더 앱 아이콘: 내 프로필에 같은 이름 앱이 있으면 그 아이콘, 없으면 첫 글자 동그라미 + 🔒 배지 */
    private fun secureFolderIcon(ctx: Context, id: String): Drawable {
        val name = secureFolderName(id)
        val key = name.replace(" ", "").lowercase()
        val pm = ctx.packageManager
        val same = runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .firstOrNull { it.loadLabel(pm).toString().replace(" ", "").lowercase() == key }
                ?.activityInfo?.packageName
        }.getOrNull()
        val base = same?.let { runCatching { pm.getApplicationIcon(it) }.getOrNull() }
            ?: letterIcon(ctx, name)
        return withBadge(ctx, base, "🔒", 0xFF5B8DEF.toInt(), 0xFF2F5BD3.toInt())
    }

    private fun letterIcon(ctx: Context, name: String): Drawable {
        val size = 192
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFF3B4A6B.toInt()
        c.drawCircle(size / 2f, size / 2f, size / 2f - 4f, p)
        p.color = android.graphics.Color.WHITE
        p.textAlign = android.graphics.Paint.Align.CENTER
        p.typeface = android.graphics.Typeface.DEFAULT_BOLD
        p.textSize = size * 0.45f
        val ch = name.trim().take(1).ifEmpty { "?" }
        c.drawText(ch, size / 2f, size / 2f - (p.descent() + p.ascent()) / 2f, p)
        return android.graphics.drawable.BitmapDrawable(ctx.resources, bmp)
    }

    // ---------------- 멀티로그인 개인용 복제본 ----------------
    // 멀티로그인 개인용(가상 공간)의 복제본은 "mlp:<가상사용자번호>:<패키지>" 로 저장한다.
    // 목록은 그 앱의 ContentProvider 에서 읽고, 실행은 그 앱의 ShortcutLaunchActivity 에 맡긴다.
    const val MLP_PKG = "com.happyfamily1984.multilogin.personal"
    private const val MLP_AUTH = "$MLP_PKG.clones"
    private const val MLP_LAUNCH = "$MLP_PKG.ShortcutLaunchActivity"
    private val cloneTitles = HashMap<String, String>()
    // 복제본에 지정한 커스텀 아이콘(PNG 바이트). 키가 있으면 조회 완료, 값이 null 이면 커스텀 없음(원본 아이콘 사용).
    private val cloneIcons = HashMap<String, ByteArray?>()

    fun isClone(id: String): Boolean = id.startsWith("mlp:")
    private fun cloneUser(id: String): Int? = id.removePrefix("mlp:").substringBefore(':').toIntOrNull()
    private fun clonePkg(id: String): String = id.removePrefix("mlp:").substringAfter(':')

    /** 멀티로그인 개인용의 복제본들 — 이름 끝에 🔗 (앱이 없으면 빈 목록) */
    fun cloneApps(ctx: Context): List<AppEntry> {
        val out = ArrayList<AppEntry>()
        runCatching {
            ctx.contentResolver.query(android.net.Uri.parse("content://$MLP_AUTH"), null, null, null, null)?.use { c ->
                val iPkg = c.getColumnIndex("pkg"); val iUser = c.getColumnIndex("user"); val iTitle = c.getColumnIndex("title")
                val iIcon = c.getColumnIndex("icon_png")   // 멀티로그인 구버전엔 없을 수 있음(-1)
                while (c.moveToNext()) {
                    val id = "mlp:${c.getInt(iUser)}:${c.getString(iPkg)}"
                    val title = c.getString(iTitle)
                    synchronized(cloneTitles) { cloneTitles[id] = title }
                    val iconBytes = if (iIcon >= 0) runCatching { c.getBlob(iIcon) }.getOrNull() else null
                    synchronized(cloneIcons) { cloneIcons[id] = iconBytes }
                    out += AppEntry("$title 🔗", id)
                }
            }
        }
        return out
    }

    private fun cloneLabel(ctx: Context, id: String): String? {
        synchronized(cloneTitles) { cloneTitles[id] }?.let { return "$it 🔗" }
        cloneApps(ctx)
        synchronized(cloneTitles) { cloneTitles[id] }?.let { return "$it 🔗" }
        return labelOf(ctx, clonePkg(id))?.let { "$it 복제 🔗" }
    }

    /** 복제본 번호: "피클 -2" 의 2. 모르면 가상사용자번호+1 */
    private fun cloneIndex(ctx: Context, id: String): String {
        val title = synchronized(cloneTitles) { cloneTitles[id] } ?: run { cloneApps(ctx); synchronized(cloneTitles) { cloneTitles[id] } }
        return title?.let { Regex("-(\\d+)$").find(it.trim())?.groupValues?.get(1) } ?: ((cloneUser(id) ?: 0) + 1).toString()
    }

    /** 원래 앱 아이콘 오른쪽 아래에 보라색 번호 배지를 붙인다 (원본 앱 스티커와 구분) */
    private fun withCloneBadge(ctx: Context, base: Drawable, number: String): Drawable =
        withBadge(ctx, base, number, 0xFFA594FA.toInt(), 0xFF6150E6.toInt())

    private fun withBadge(ctx: Context, base: Drawable, number: String, c1: Int, c2: Int): Drawable {
        val size = 192
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        base.setBounds(0, 0, size, size)
        base.draw(c)
        val r = size * 0.23f
        val cx = size - r - 2f
        val cy = size - r - 2f
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.color = android.graphics.Color.WHITE
        c.drawCircle(cx, cy, r + 6f, p)
        p.shader = android.graphics.LinearGradient(cx - r, cy - r, cx + r, cy + r,
            c1, c2, android.graphics.Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, p)
        p.shader = null
        p.color = android.graphics.Color.WHITE
        p.textAlign = android.graphics.Paint.Align.CENTER
        p.typeface = android.graphics.Typeface.DEFAULT_BOLD
        p.textSize = if (number.length >= 2) r * 1.05f else r * 1.35f
        c.drawText(number, cx, cy - (p.descent() + p.ascent()) / 2f, p)
        return android.graphics.drawable.BitmapDrawable(ctx.resources, bmp)
    }

    /** 멀티로그인에서 복제본에 지정한 커스텀 아이콘(없으면 null). 목록을 아직 안 읽었으면 한 번 읽어 채운다. */
    private fun cloneCustomIcon(ctx: Context, id: String): Drawable? {
        val loaded = synchronized(cloneIcons) { cloneIcons.containsKey(id) }
        if (!loaded) cloneApps(ctx)
        val bytes = synchronized(cloneIcons) { cloneIcons[id] } ?: return null
        val bmp = runCatching { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
        return android.graphics.drawable.BitmapDrawable(ctx.resources, bmp)
    }

    private fun launchClone(ctx: Context, id: String): Boolean {
        val user = cloneUser(id) ?: return false
        val intent = Intent(Intent.ACTION_VIEW).setClassName(MLP_PKG, MLP_LAUNCH)
            .putExtra("pkg", clonePkg(id)).putExtra("user", user)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(intent) }.isSuccess
    }

    fun pkgOf(id: String): String = id.substringBefore('@')

    private fun userOf(ctx: Context, id: String): UserHandle? {
        if (!isOtherProfile(id)) return Process.myUserHandle()
        val serial = id.substringAfter('@').toLongOrNull() ?: return null
        return runCatching { ctx.getSystemService(UserManager::class.java).getUserForSerialNumber(serial) }.getOrNull()
    }

    const val UNLOCK_PREFIX = "unlock:"

    /** "업무 피클"·"보안 폴더 피클"처럼 어느 프로필인지 붙인 이름 (시스템이 안 붙여 주면 💼) */
    private fun profileLabel(ctx: Context, label: String, u: UserHandle): String {
        val badged = runCatching { ctx.packageManager.getUserBadgedLabel(label, u).toString() }.getOrNull()
        return if (badged.isNullOrBlank() || badged == label) "$label 💼" else "$badged 💼"
    }

    /** 프로필 이름(시스템이 붙여 주는 앞말, 없으면 번호) */
    private fun profileName(ctx: Context, u: UserHandle): String {
        val b = runCatching { ctx.packageManager.getUserBadgedLabel("", u).toString().trim() }.getOrNull()
        if (!b.isNullOrBlank()) return b
        val serial = runCatching { ctx.getSystemService(UserManager::class.java).getSerialNumberForUser(u) }.getOrNull()
        return "프로필 $serial"
    }

    /** 일시 중지됐거나(업무 프로필 끔) 잠겨 있으면(재부팅 뒤 보안 폴더 등) true */
    private fun profileLocked(ctx: Context, u: UserHandle): Boolean {
        val um = ctx.getSystemService(UserManager::class.java)
        if (runCatching { um.isQuietModeEnabled(u) }.getOrDefault(false)) return true
        return !runCatching { um.isUserUnlocked(u) }.getOrDefault(true)
    }

    fun isProfileLocked(ctx: Context, id: String): Boolean {
        if (!isOtherProfile(id)) return false
        val u = userOf(ctx, id) ?: return false
        return profileLocked(ctx, u)
    }

    /** 잠긴 프로필 열어 달라고 요청: 일시 중지면 켜기 요청, 아니면 보안 폴더 앱을 열어 잠금 풀기 */
    fun unlockProfile(ctx: Context, serial: Long): Boolean {
        val um = ctx.getSystemService(UserManager::class.java)
        val u = runCatching { um.getUserForSerialNumber(serial) }.getOrNull()
        if (u != null && android.os.Build.VERSION.SDK_INT >= 28 &&
            runCatching { um.isQuietModeEnabled(u) }.getOrDefault(false)) {
            if (runCatching { um.requestQuietModeEnabled(false, u) }.isSuccess) return true
        }
        return openSecureFolder(ctx)
    }

    private fun openSecureFolder(ctx: Context): Boolean {
        val intent = ctx.packageManager.getLaunchIntentForPackage(SF_PKG) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching { ctx.startActivity(intent) }.isSuccess
    }

    /** 내 프로필을 뺀 다른 프로필(업무 프로필 등) 목록 */
    private fun otherProfiles(ctx: Context): List<UserHandle> = runCatching {
        val me = Process.myUserHandle()
        ctx.getSystemService(LauncherApps::class.java).profiles.filter { it != me }
    }.getOrDefault(emptyList())

    /** 다른 프로필의 실행 가능한 앱들 — 이름 끝에 💼 */
    private fun otherProfileApps(ctx: Context): List<AppEntry> {
        val la = ctx.getSystemService(LauncherApps::class.java) ?: return emptyList()
        val um = ctx.getSystemService(UserManager::class.java)
        val out = ArrayList<AppEntry>()
        for (u in otherProfiles(ctx)) {
            val serial = runCatching { um.getSerialNumberForUser(u) }.getOrNull() ?: continue
            val list = runCatching { la.getActivityList(null, u) }.getOrNull().orEmpty()
            if (list.isEmpty() && profileLocked(ctx, u)) {
                // 잠긴 프로필(재부팅 직후 보안 폴더 등)은 앱 목록을 안 준다 → 잠금 풀기 항목
                out += AppEntry("🔓 잠긴 프로필 열기 (${profileName(ctx, u)}) — 잠금을 풀면 앱이 보여요", "$UNLOCK_PREFIX$serial")
                continue
            }
            for (a in list) {
                val pkg = a.componentName.packageName
                out += AppEntry(profileLabel(ctx, a.label.toString(), u), "$pkg@$serial")
            }
        }
        return out.distinctBy { it.packageName }.sortedBy { it.label }
    }

    /** 앱 아이콘 (다른 프로필 앱은 💼 표시가 붙은 아이콘). 없으면 null */
    // 아이콘 캐시: 폴더를 펼칠 때마다 아이콘을 새로 만들면 늦었다(특히 보안 폴더 아이콘은
    // 앱 목록 전체를 읽고, 다른 프로필·복제본 아이콘은 시스템/다른 앱에 묻는다).
    // 1.47.2: "가끔 느림" — 10분이 지나면 메인 스레드에서 다시 만들었고, 앱이 다시 켜지면 캐시가 비었다.
    // 이제 오래된 그림도 바로 쓰고 새로 만들기는 뒤에서 하며, 그림을 파일(cacheDir/icons)에도 남겨
    // 앱이 다시 켜진 직후에도 바로 읽는다. 메인 스레드에서 새로 만드는 건 처음 한 번뿐.
    private const val ICON_TTL_MS = 10 * 60_000L
    private val iconCache = HashMap<String, Pair<Long, android.graphics.Bitmap>>()
    private val iconRefreshing = HashSet<String>()

    private fun iconFile(ctx: Context, id: String): java.io.File {
        val name = java.security.MessageDigest.getInstance("SHA-1").digest(id.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return java.io.File(java.io.File(ctx.cacheDir, "icons"), "$name.png")
    }

    fun iconOf(ctx: Context, id: String): Drawable? {
        val now = android.os.SystemClock.elapsedRealtime()
        val cached = synchronized(iconCache) { iconCache[id] }
        if (cached != null) {
            if (now - cached.first >= ICON_TTL_MS) refreshIconAsync(ctx, id)
            return android.graphics.drawable.BitmapDrawable(ctx.resources, cached.second)
        }
        // 파일에 남겨 둔 그림(앱이 다시 켜진 직후) → 바로 쓰고 뒤에서 새로 만듦
        val f = iconFile(ctx, id)
        if (f.exists()) {
            val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(f.path) }.getOrNull()
            if (bmp != null) {
                synchronized(iconCache) { iconCache[id] = 0L to bmp } // 0 = 오래된 것으로 표시
                refreshIconAsync(ctx, id)
                return android.graphics.drawable.BitmapDrawable(ctx.resources, bmp)
            }
        }
        val bmp = buildIcon(ctx, id)
            ?: return if (isOtherProfile(id) && exists(ctx, id)) // 잠긴 프로필: 자리표시 아이콘(누르면 잠금 풀기)
                withBadge(ctx, letterIcon(ctx, "💼"), "🔒", 0xFF5B8DEF.toInt(), 0xFF2F5BD3.toInt()) else null
        return android.graphics.drawable.BitmapDrawable(ctx.resources, bmp)
    }

    /** 아이콘을 새로 만들어 메모리·파일 캐시에 넣는다 (null = 앱 없음) */
    private fun buildIcon(ctx: Context, id: String): android.graphics.Bitmap? {
        val d = computeIcon(ctx, id)
        if (d == null) { // 앱이 없어짐 → 남겨 둔 그림도 지워 다음에 스티커가 정리되게 (잠겨서 안 보일 땐 그대로)
            if (exists(ctx, id)) return null
            synchronized(iconCache) { iconCache.remove(id) }
            runCatching { iconFile(ctx, id).delete() }
            return null
        }
        val bmp = runCatching { toBitmap(d) }.getOrNull() ?: return null
        synchronized(iconCache) { iconCache[id] = android.os.SystemClock.elapsedRealtime() to bmp }
        runCatching {
            val f = iconFile(ctx, id)
            f.parentFile?.mkdirs()
            val tmp = java.io.File(f.path + ".tmp")
            tmp.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            tmp.renameTo(f)
        }
        return bmp
    }

    private fun refreshIconAsync(ctx: Context, id: String) {
        if (!synchronized(iconRefreshing) { iconRefreshing.add(id) }) return
        val app = ctx.applicationContext
        Thread {
            try { runCatching { buildIcon(app, id) } } finally { synchronized(iconRefreshing) { iconRefreshing.remove(id) } }
        }.apply { isDaemon = true }.start()
    }

    /** 폴더 안 버튼 아이콘을 미리 만들어 둔다(백그라운드) — 처음 펼칠 때도 바로 열리게 */
    fun prewarmIcons(ctx: Context, ids: Collection<String>) {
        val now = android.os.SystemClock.elapsedRealtime()
        for (id in ids) {
            val c = synchronized(iconCache) { iconCache[id] }
            if (c == null || now - c.first >= ICON_TTL_MS / 2) refreshIconAsync(ctx, id)
        }
    }

    fun clearIconCache() = synchronized(iconCache) { iconCache.clear() }

    private fun toBitmap(d: Drawable): android.graphics.Bitmap {
        if (d is android.graphics.drawable.BitmapDrawable && d.bitmap != null) return d.bitmap
        val size = 192
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        d.setBounds(0, 0, size, size)
        d.draw(c)
        return bmp
    }

    private fun computeIcon(ctx: Context, id: String): Drawable? {
        if (isSecureFolder(id)) return secureFolderIcon(ctx, id)
        if (isClone(id)) {
            // 사용자가 복제본에 따로 지정한 이미지가 있으면 그걸, 없으면 원본 앱 아이콘을 쓴다.
            val base = cloneCustomIcon(ctx, id)
                ?: runCatching { ctx.packageManager.getApplicationIcon(clonePkg(id)) }.getOrNull()
                ?: return null
            return withCloneBadge(ctx, base, cloneIndex(ctx, id))
        }
        if (!isOtherProfile(id)) return runCatching { ctx.packageManager.getApplicationIcon(id) }.getOrNull()
        val user = userOf(ctx, id) ?: return null
        val a = runCatching {
            ctx.getSystemService(LauncherApps::class.java).getActivityList(pkgOf(id), user).firstOrNull()
        }.getOrNull() ?: return null
        return runCatching { a.getBadgedIcon(0) }.getOrNull()
    }

    /** 앱 이름 (다른 프로필 앱은 끝에 💼). 없으면 null */
    fun labelOfId(ctx: Context, id: String): String? {
        if (isSecureFolder(id)) return "${secureFolderName(id)} 🔐"
        if (isClone(id)) return cloneLabel(ctx, id)
        if (!isOtherProfile(id)) return labelOf(ctx, id)
        val user = userOf(ctx, id) ?: return null
        val a = runCatching {
            ctx.getSystemService(LauncherApps::class.java).getActivityList(pkgOf(id), user).firstOrNull()
        }.getOrNull() ?: return null
        return profileLabel(ctx, a.label.toString(), user)
    }

    /** 앱이 아직 있는지 (다른 프로필이 잠깐 꺼져 있으면 있는 것으로 본다 — 스티커를 지우지 않게) */
    fun exists(ctx: Context, id: String): Boolean {
        if (isSecureFolder(id)) return true // 보안 폴더 안은 볼 수 없으니 지우지 않는다
        // 복제본: 멀티로그인 개인용과 원본 앱이 설치돼 있으면 있는 것으로 본다
        if (isClone(id)) return labelOf(ctx, MLP_PKG) != null && labelOf(ctx, clonePkg(id)) != null
        if (!isOtherProfile(id)) return labelOf(ctx, id) != null
        // 1.47.3: 재부팅 뒤 보안 폴더처럼 잠긴 프로필은 앱 목록을 안 줘서 '앱 없음'으로 보고 스티커를 지웠다.
        // 프로필을 못 찾거나 잠겨 있으면 지우지 않는다(정말 지우려면 길게 누르거나 설정에서 X).
        val user = userOf(ctx, id) ?: return true
        if (profileLocked(ctx, user)) return true
        return labelOfId(ctx, id) != null
    }

    /** 앱 실행. 다른 프로필 앱은 LauncherApps 로 그 프로필에서 연다. 성공하면 true */
    fun launch(ctx: Context, id: String): Boolean {
        if (isSecureFolder(id)) {
            if (!openSecureFolder(ctx)) return false
            RestartAccessibilityService.instance?.openSecureFolderApp(secureFolderName(id))
            return true
        }
        if (isClone(id)) return launchClone(ctx, id)
        if (!isOtherProfile(id)) {
            val intent = ctx.packageManager.getLaunchIntentForPackage(id) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { ctx.startActivity(intent) }.isSuccess
        }
        val user = userOf(ctx, id) ?: return false
        val la = ctx.getSystemService(LauncherApps::class.java)
        val um = ctx.getSystemService(UserManager::class.java)
        // 업무 프로필이 일시 중지돼 있으면 켜 달라고 요청(시스템이 확인 창을 띄움)
        if (android.os.Build.VERSION.SDK_INT >= 28 && runCatching { um.isQuietModeEnabled(user) }.getOrDefault(false)) {
            runCatching { um.requestQuietModeEnabled(false, user) }
        }
        val a = runCatching { la.getActivityList(pkgOf(id), user).firstOrNull() }.getOrNull()
        if (a == null) {
            // 잠겨 있으면 그 프로필 잠금 풀기부터 (보안 폴더)
            if (profileLocked(ctx, user)) openSecureFolder(ctx)
            return false
        }
        return runCatching { la.startMainActivity(a.componentName, user, null, null) }.isSuccess
    }

    /** 스티커로 고를 수 있는 앱: 내 프로필 앱 + 다른 프로필(업무 등) 앱 + 멀티로그인 개인용 복제본 */
    fun launchableAppsAllProfiles(context: Context): List<AppEntry> =
        launchableApps(context) + otherProfileApps(context) + cloneApps(context)

    /** 실행 가능한(런처에 보이는) 앱 목록. 배민커넥트로 보이는 앱이 맨 위로 온다. */
    fun launchableApps(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .sortedWith(compareByDescending<AppEntry> { score(it) }.thenBy { it.label })
    }

    /** 설치된 앱 중 배민커넥트를 자동으로 찾는다. 못 찾으면 null */
    fun detectBaeminConnect(context: Context): AppEntry? =
        launchableApps(context).firstOrNull { score(it) > 0 }

    fun isBaeminConnectLike(entry: AppEntry) = score(entry) > 0

    private fun score(e: AppEntry): Int {
        val label = e.label.replace(" ", "").lowercase()
        val pkg = e.packageName.lowercase()
        return when {
            label.contains("배민커넥트") -> 3
            pkg.startsWith("com.woowahan") && (label.contains("커넥트") || label.contains("connect")) -> 2
            pkg.startsWith("com.woowahan") && pkg.contains("connect") -> 1
            else -> 0
        }
    }

    /** 카카오퀵(기사용) 앱으로 보이는 앱을 찾는다. 못 찾으면 null */
    fun detectKakaoQuick(context: Context): AppEntry? =
        launchableApps(context).filter { kakaoScore(it) > 0 }.maxByOrNull { kakaoScore(it) }

    fun kakaoScore(e: AppEntry): Int {
        val label = e.label.replace(" ", "").lowercase()
        val pkg = e.packageName.lowercase()
        return when {
            label.contains("카카오") && label.contains("픽커") -> 5 // 카카오 T 픽커
            label.contains("카카오") && label.contains("퀵") -> 4
            pkg.contains("kakao") && (pkg.contains("quick") || pkg.contains("picker")) -> 3
            label.contains("퀵") && (label.contains("기사") || label.contains("픽커")) -> 2
            pkg.contains("kakao") && pkg.contains("driver") -> 1
            else -> 0
        }
    }

    fun labelOf(context: Context, pkg: String): String? = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }
}
