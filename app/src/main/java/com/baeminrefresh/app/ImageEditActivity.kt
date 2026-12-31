package com.baeminrefresh.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 캡쳐한 사진 편집(1.48.0, 1.48.1 자르기 중심): 자르기 틀이 항상 떠 있어 모서리·변을 끌면 영역 조절,
 * 보조로 네모·원·타원·밑줄·직선·화살표·펜, 색·굵기 조절, 되돌리기, 저장(자른 새 파일)·공유.
 * 캡쳐 직후 뜨는 '저장했어요 · 눌러서 편집' 안내를 누르면 열린다 (intent.data = 사진 Uri).
 */
class ImageEditActivity : AppCompatActivity() {

    private lateinit var canvasView: EditCanvasView
    private val toolViews = HashMap<Tool, TextView>()
    private val colorViews = ArrayList<Pair<Int, View>>()
    private lateinit var widthLabel: TextView
    private lateinit var cropBar: LinearLayout
    private lateinit var toolPanel: LinearLayout
    private var srcUri: Uri? = null
    private val sp by lazy { getSharedPreferences("image_edit", Context.MODE_PRIVATE) }

    override fun onResume() {
        super.onResume()
        FloatingService.instance?.setEditorOpen(true)
    }

    override fun onPause() {
        super.onPause()
        FloatingService.instance?.setEditorOpen(false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        srcUri = intent.data
        // 캡쳐 원본 해상도 파일이 있으면 그걸로 편집 (갤러리 저장본은 저용량이라 흐릴 수 있음)
        val origPath = intent.getStringExtra(EXTRA_ORIG)
        val bmp = origPath?.let { java.io.File(it) }?.takeIf { it.exists() }?.let { loadBitmap(Uri.fromFile(it)) }
            ?: srcUri?.let { loadBitmap(it) }
        if (bmp == null) {
            Toast.makeText(this, "사진을 열지 못했어요", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        canvasView = EditCanvasView(this, bmp)
        canvasView.color = sp.getInt("color", COLORS[0])
        canvasView.strokeDp = sp.getInt("width", 4).toFloat()
        val root = buildUi()
        setContentView(root)
        // 안드로이드 15 전체 화면(edge-to-edge): 상태바·내비게이션바만큼 안쪽으로
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        selectTool(Tool.CROP) // 열면 자르기부터
        updateColorViews()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = onBack()
        })
    }

    // ---------------- 화면 구성 ----------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF111416.toInt())
        }
        // 위: 뒤로 · 되돌리기 · 공유 · 저장
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        top.addView(barButton("← 닫기") { onBack() })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(barButton("↶ 되돌리기") { if (!canvasView.undo()) toast("되돌릴 게 없어요") })
        top.addView(barButton("공유") { save(share = true) })
        top.addView(barButton("저장", accent = true) { save(share = false) })
        root.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(canvasView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // 안내 + 자르기 원래대로
        cropBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(8), dp(2))
            addView(TextView(this@ImageEditActivity).apply {
                text = "모서리·테두리를 끌어 자를 영역을 정해요"
                setTextColor(0xFFB0BEC5.toInt())
                textSize = 13f
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(barButton("⛶ 전체") { canvasView.resetCropUndoable() })
            addView(barButton("✂ 적용", accent = true) {
                when (canvasView.applyCrop()) {
                    1 -> { selectTool(Tool.RECT); toast("잘랐어요. 이어서 편집하세요") }
                    0 -> toast("먼저 모서리를 끌어 자를 영역을 정해 주세요")
                    else -> toast("자르지 못했어요")
                }
            })
        }
        root.addView(cropBar)

        toolPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(10))
        }
        // 도구
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (t in Tool.values()) {
            val tv = chip(t.label) { selectTool(t) }
            toolViews[t] = tv
            tools.addView(tv)
        }
        toolPanel.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tools) })
        // 색
        val colors = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(4)) }
        for (c in COLORS) {
            val v = View(this)
            val size = dp(34)
            v.layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(10) }
            v.setOnClickListener {
                canvasView.color = c
                sp.edit().putInt("color", c).apply()
                updateColorViews()
            }
            colorViews += c to v
            colors.addView(v)
        }
        toolPanel.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(colors) })
        // 굵기
        val widthRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        widthLabel = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; minWidth = dp(70) }
        val seek = SeekBar(this).apply {
            max = MAX_WIDTH - 1
            progress = canvasView.strokeDp.toInt() - 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    canvasView.strokeDp = (p + 1).toFloat()
                    updateWidthLabel()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { sp.edit().putInt("width", canvasView.strokeDp.toInt()).apply() }
            })
        }
        widthRow.addView(widthLabel)
        widthRow.addView(seek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        toolPanel.addView(widthRow)
        updateWidthLabel()
        root.addView(toolPanel)
        return root
    }

    private fun barButton(text: String, accent: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(Color.WHITE)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(if (accent) 0xFF2AC1BC.toInt() else 0xFF2A3034.toInt())
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = dp(6) }
        setOnClickListener { onClick() }
    }

    private fun chip(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(Color.WHITE)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginEnd = dp(6) }
        setOnClickListener { onClick() }
    }

    private fun selectTool(t: Tool) {
        canvasView.tool = t
        for ((tool, v) in toolViews) {
            v.background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (tool == t) 0xFF2AC1BC.toInt() else 0xFF2A3034.toInt())
            }
        }
    }

    private fun updateColorViews() {
        for ((c, v) in colorViews) {
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(c)
                val sel = c == canvasView.color
                setStroke(if (sel) dp(4) else dp(1), if (sel) 0xFF2AC1BC.toInt() else 0xFF888888.toInt())
            }
        }
    }

    private fun updateWidthLabel() {
        widthLabel.text = "굵기 ${canvasView.strokeDp.toInt()}"
    }

    // ---------------- 뒤로 · 저장 ----------------

    private fun onBack() {
        if (!canvasView.hasChanges()) { finish(); return }
        AlertDialog.Builder(this)
            .setMessage("편집한 내용을 저장하지 않고 닫을까요?")
            .setPositiveButton("닫기") { _, _ -> finish() }
            .setNegativeButton("계속 편집", null)
            .show()
    }

    private fun save(share: Boolean) {
        if (saving) return
        val rendered = canvasView.render() ?: run { toast("저장하지 못했어요"); return }
        saving = true
        toast("선명하게 다듬어 저장하는 중…")
        Thread {
            val (out, enhanced) = enhance(rendered)
            if (out !== rendered) rendered.recycle()
            runOnUiThread { saving = false; if (!isFinishing) writeOut(out, enhanced, share) else out.recycle() }
        }.start()
    }

    private var saving = false

    /**
     * 해상도 자동 개선: 좁으면(가로 1080 미만) 부드럽게 키운 뒤(최대 2배) 글자 테두리를 살짝 또렷하게(언샤프 마스크).
     * 없는 정보를 만들 수는 없지만, 작게 자른 캡쳐가 확대해 볼 때 덜 뭉개진다.
     */
    private fun enhance(src: Bitmap): Pair<Bitmap, Boolean> = runCatching {
        if (src.width >= ENHANCE_MIN_WIDTH) return@runCatching src to false
        val f = min(2f, ENHANCE_MIN_WIDTH.toFloat() / src.width)
        if (f < 1.15f) return@runCatching src to false
        val w = (src.width * f).toInt()
        val h = (src.height * f).toInt()
        val big = Bitmap.createScaledBitmap(src, w, h, true)
        sharpen(big, 0.6f)
        big to true
    }.getOrDefault(src to false)

    /** 3x3 흐림과의 차이를 더하는 언샤프 마스크 (제자리에서) */
    private fun sharpen(b: Bitmap, amount: Float) {
        val w = b.width
        val h = b.height
        if (w < 3 || h < 3) return
        val src = IntArray(w * h)
        b.getPixels(src, 0, w, 0, 0, w, h)
        val dst = src.copyOf()
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                var sr = 0; var sg = 0; var sb = 0
                for (dy in -w..w step w) for (dx in -1..1) {
                    val p = src[i + dy + dx]
                    sr += (p shr 16) and 0xFF; sg += (p shr 8) and 0xFF; sb += p and 0xFF
                }
                val p = src[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val bl = p and 0xFF
                val nr = (r + amount * (r - sr / 9f)).toInt().coerceIn(0, 255)
                val ng = (g + amount * (g - sg / 9f)).toInt().coerceIn(0, 255)
                val nb = (bl + amount * (bl - sb / 9f)).toInt().coerceIn(0, 255)
                dst[i] = (p and 0xFF000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        b.setPixels(dst, 0, w, 0, 0, w, h)
    }

    private fun writeOut(out: Bitmap, enhanced: Boolean, share: Boolean) {
        // 편집본은 화질 설정과 상관없이 선명하게: 고화질 설정이면 PNG, 아니면 JPEG 95
        val png = Prefs(this).mediaQuality == Prefs.QUALITY_HIGH
        val outW = out.width
        val outH = out.height
        val name = "baeminrefresh_edit_" + System.currentTimeMillis() + if (png) ".png" else ".jpg"
        val uri = runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, if (png) "image/png" else "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/BaeminRefresh")
                }
            }
            val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
            contentResolver.openOutputStream(u)?.use { os ->
                if (png) out.compress(Bitmap.CompressFormat.PNG, 100, os) else out.compress(Bitmap.CompressFormat.JPEG, 95, os)
            } ?: return@runCatching null
            u
        }.getOrNull()
        out.recycle()
        if (uri == null) { toast("저장하지 못했어요"); return }
        canvasView.markSaved()
        if (share) {
            val send = Intent(Intent.ACTION_SEND).setType(if (png) "image/png" else "image/jpeg")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { startActivity(Intent.createChooser(send, "공유")) }
            toast("편집본을 저장하고 공유해요")
        } else {
            toast(if (enhanced) "편집본을 선명하게 키워 저장했어요 (${outW}×${outH})" else "편집본을 저장했어요 (${outW}×${outH})")
            finish()
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun loadBitmap(uri: Uri): Bitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (max(opts.outWidth, opts.outHeight) / sample > 4096) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val b = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return@runCatching null
        if (b.isMutable) b else b.copy(Bitmap.Config.ARGB_8888, true).also { b.recycle() }
    }.getOrNull()

    enum class Tool(val label: String) {
        CROP("✂ 자르기"), RECT("▭ 네모"), CIRCLE("◯ 원"), OVAL("⬭ 타원"), UNDERLINE("＿ 밑줄"),
        LINE("╱ 직선"), ARROW("➜ 화살표"), PEN("✎ 펜")
    }

    companion object {
        const val MAX_WIDTH = 40
        val COLORS = intArrayOf(
            0xFFE53935.toInt(), 0xFFFF9800.toInt(), 0xFFFFEB3B.toInt(), 0xFF43A047.toInt(),
            0xFF1E88E5.toInt(), 0xFF8E24AA.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt()
        )

        const val EXTRA_ORIG = "orig_path"
        /** 자른 결과가 이보다 좁으면 자동으로 키우고 선명하게 (최대 2배) */
        const val ENHANCE_MIN_WIDTH = 1080

        fun open(ctx: Context, uri: Uri, origPath: String? = null) {
            val i = Intent(ctx, ImageEditActivity::class.java).setData(uri)
                .putExtra(EXTRA_ORIG, origPath)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { ctx.startActivity(i) }
        }
    }
}

/** 사진과 그 위에 그린 도형을 보여 주고 손가락으로 그리게 하는 화면 */
class EditCanvasView(ctx: Context, private var base: Bitmap) : View(ctx) {

    private sealed class Shape {
        abstract val color: Int
        abstract val width: Float
        data class Box(val kind: ImageEditActivity.Tool, val r: RectF, override val color: Int, override val width: Float) : Shape()
        data class Seg(val arrow: Boolean, val a: PointF, val b: PointF, override val color: Int, override val width: Float) : Shape()
        data class Free(val path: Path, override val color: Int, override val width: Float) : Shape()
    }

    private sealed class Undo {
        object AddShape : Undo()
        class Crop(val prev: RectF) : Undo()
        class Apply(val prevBase: Bitmap, val prevShapes: List<Shape>, val prevCrop: RectF) : Undo()
    }

    /** CROP = 자르기만(안쪽을 끌면 틀 이동). 다른 도구라도 모서리·테두리 근처를 누르면 자르기 조절 */
    var tool = ImageEditActivity.Tool.CROP
        set(v) { field = v; invalidate() }
    var color = Color.RED
    /** 굵기(화면 dp 기준). 사진 좌표로는 화면 배율에 맞춰 바꿔 저장한다 */
    var strokeDp = 4f

    private val shapes = ArrayList<Shape>()
    private val undoStack = ArrayList<Undo>()
    private var savedMark = 0
    private var draft: Shape? = null
    private var start = PointF()
    private var freePath: Path? = null
    private val crop = RectF(0f, 0f, base.width.toFloat(), base.height.toFloat())
    private val cropBefore = RectF()
    private var cropDrag = 0 // 0 없음, 1 이동, 비트로 왼(2) 위(4) 오른(8) 아래(16)
    private var last = PointF()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dimPaint = Paint().apply { color = 0x99000000.toInt() }
    private val cropLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private var scale = 1f
    private var offX = 0f
    private var offY = 0f
    private val density = resources.displayMetrics.density

    fun hasChanges() = undoStack.size != savedMark
    fun markSaved() { savedMark = undoStack.size }

    private fun layoutImage() {
        if (width == 0 || height == 0) return
        val pad = 22 * density // 모서리 손잡이를 잡기 쉽게 여백
        val w = width - pad * 2
        val h = height - pad * 2
        scale = min(w / base.width, h / base.height)
        offX = (width - base.width * scale) / 2f
        offY = (height - base.height * scale) / 2f
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { layoutImage() }

    private fun toImg(x: Float, y: Float) = PointF(
        ((x - offX) / scale).coerceIn(0f, base.width.toFloat()),
        ((y - offY) / scale).coerceIn(0f, base.height.toFloat())
    )

    /** 화면 굵기(dp) → 사진 픽셀 굵기 */
    private fun imgWidth() = strokeDp * density / scale

    override fun onDraw(c: Canvas) {
        layoutImage()
        c.save()
        c.translate(offX, offY)
        c.scale(scale, scale)
        c.drawBitmap(base, 0f, 0f, bmpPaint)
        for (s in shapes) drawShape(c, s)
        draft?.let { drawShape(c, it) }
        c.restore()
        drawCrop(c)
    }

    private fun drawShape(c: Canvas, s: Shape) {
        paint.color = s.color
        paint.strokeWidth = s.width
        paint.style = Paint.Style.STROKE
        when (s) {
            is Shape.Box -> when (s.kind) {
                ImageEditActivity.Tool.RECT -> c.drawRect(s.r, paint)
                else -> c.drawOval(s.r, paint) // 원·타원
            }
            is Shape.Seg -> {
                c.drawLine(s.a.x, s.a.y, s.b.x, s.b.y, paint)
                if (s.arrow) drawArrowHead(c, s)
            }
            is Shape.Free -> c.drawPath(s.path, paint)
        }
    }

    private fun drawArrowHead(c: Canvas, s: Shape.Seg) {
        val dx = s.b.x - s.a.x
        val dy = s.b.y - s.a.y
        val len = kotlin.math.hypot(dx, dy)
        if (len < 1f) return
        val head = max(s.width * 4f, 18f)
        val ux = dx / len
        val uy = dy / len
        val bx = s.b.x - ux * head
        val by = s.b.y - uy * head
        val px = -uy * head * 0.6f
        val py = ux * head * 0.6f
        val p = Path().apply {
            moveTo(s.b.x, s.b.y); lineTo(bx + px, by + py); lineTo(bx - px, by - py); close()
        }
        paint.style = Paint.Style.FILL
        c.drawPath(p, paint)
        paint.style = Paint.Style.STROKE
    }

    private fun viewRect(r: RectF) = RectF(offX + r.left * scale, offY + r.top * scale, offX + r.right * scale, offY + r.bottom * scale)

    private fun drawCrop(c: Canvas) {
        val v = viewRect(crop)
        val img = viewRect(RectF(0f, 0f, base.width.toFloat(), base.height.toFloat()))
        c.drawRect(img.left, img.top, img.right, v.top, dimPaint)
        c.drawRect(img.left, v.bottom, img.right, img.bottom, dimPaint)
        c.drawRect(img.left, v.top, v.left, v.bottom, dimPaint)
        c.drawRect(v.right, v.top, img.right, v.bottom, dimPaint)
        cropLine.strokeWidth = 1.5f * density
        c.drawRect(v, cropLine)
        // 삼등분 안내선(자르기 도구일 때)
        if (tool == ImageEditActivity.Tool.CROP) {
            cropLine.strokeWidth = 0.8f * density
            for (i in 1..2) {
                val x = v.left + v.width() * i / 3f
                val y = v.top + v.height() * i / 3f
                c.drawLine(x, v.top, x, v.bottom, cropLine)
                c.drawLine(v.left, y, v.right, y, cropLine)
            }
        }
        // 모서리 ㄱ자 손잡이 + 변 가운데 막대
        handlePaint.strokeWidth = 5 * density
        handlePaint.style = Paint.Style.STROKE
        handlePaint.strokeCap = Paint.Cap.SQUARE
        val L = min(22 * density, min(v.width(), v.height()) / 3f)
        for ((x, sx) in listOf(v.left to 1f, v.right to -1f)) for ((y, sy) in listOf(v.top to 1f, v.bottom to -1f)) {
            c.drawLine(x, y, x + L * sx, y, handlePaint)
            c.drawLine(x, y, x, y + L * sy, handlePaint)
        }
        val m = L / 2f
        val cx = v.centerX()
        val cy = v.centerY()
        c.drawLine(cx - m, v.top, cx + m, v.top, handlePaint)
        c.drawLine(cx - m, v.bottom, cx + m, v.bottom, handlePaint)
        c.drawLine(v.left, cy - m, v.left, cy + m, handlePaint)
        c.drawLine(v.right, cy - m, v.right, cy + m, handlePaint)
    }

    private fun isFull() = crop.left <= 0.5f && crop.top <= 0.5f &&
        crop.right >= base.width - 0.5f && crop.bottom >= base.height - 0.5f

    /** ⛶ 전체: 자르기 틀을 사진 전체로 (되돌리기 가능) */
    fun resetCropUndoable() {
        if (isFull()) return
        undoStack.add(Undo.Crop(RectF(crop)))
        crop.set(0f, 0f, base.width.toFloat(), base.height.toFloat())
        invalidate()
    }

    /** 누른 곳이 자르기 틀의 모서리·테두리 근처인지 (비트: 왼2 위4 오른8 아래16) */
    private fun cropEdgeAt(x: Float, y: Float): Int {
        val v = viewRect(crop)
        val t = 30 * density
        if (x < v.left - t || x > v.right + t || y < v.top - t || y > v.bottom + t) return 0
        var m = 0
        if (abs(x - v.left) < t) m = m or 2 else if (abs(x - v.right) < t) m = m or 8
        if (abs(y - v.top) < t) m = m or 4 else if (abs(y - v.bottom) < t) m = m or 16
        return m
    }

    private var touchMode = 0 // 0 그리기, 1 자르기

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val edge = cropEdgeAt(e.x, e.y)
            touchMode = if (edge != 0 || tool == ImageEditActivity.Tool.CROP) 1 else 0
        }
        if (touchMode == 1) return cropTouch(e)
        val p = toImg(e.x, e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                start = p
                if (tool == ImageEditActivity.Tool.PEN) {
                    freePath = Path().apply { moveTo(p.x, p.y) }
                    draft = Shape.Free(freePath!!, color, imgWidth())
                } else draft = makeShape(start, p)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (tool == ImageEditActivity.Tool.PEN) freePath?.lineTo(p.x, p.y) else draft = makeShape(start, p)
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val d = draft
                draft = null
                freePath = null
                // 거의 안 움직였으면(실수 탭) 그리지 않는다
                val moved = abs(p.x - start.x) * scale > 6 * density || abs(p.y - start.y) * scale > 6 * density
                if (d != null && moved) {
                    shapes.add(d)
                    undoStack.add(Undo.AddShape)
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { draft = null; freePath = null; invalidate() }
        }
        return true
    }

    private fun makeShape(a: PointF, b: PointF): Shape {
        val w = imgWidth()
        return when (tool) {
            ImageEditActivity.Tool.RECT, ImageEditActivity.Tool.OVAL ->
                Shape.Box(tool, RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y)), color, w)
            ImageEditActivity.Tool.CIRCLE -> {
                // 정원: 누른 곳에서 끈 쪽으로 정사각형
                val side = max(abs(b.x - a.x), abs(b.y - a.y))
                val x2 = if (b.x >= a.x) a.x + side else a.x - side
                val y2 = if (b.y >= a.y) a.y + side else a.y - side
                Shape.Box(tool, RectF(min(a.x, x2), min(a.y, y2), max(a.x, x2), max(a.y, y2)), color, w)
            }
            ImageEditActivity.Tool.UNDERLINE -> Shape.Seg(false, PointF(a.x, a.y), PointF(b.x, a.y), color, w) // 가로로만
            ImageEditActivity.Tool.ARROW -> Shape.Seg(true, PointF(a.x, a.y), PointF(b.x, b.y), color, w)
            else -> Shape.Seg(false, PointF(a.x, a.y), PointF(b.x, b.y), color, w)
        }
    }

    private fun cropTouch(e: MotionEvent): Boolean {
        val p = toImg(e.x, e.y)
        val minSize = 40 * density / scale
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val m = cropEdgeAt(e.x, e.y)
                cropDrag = if (m != 0) m else if (crop.contains(p.x, p.y) && !isFull()) 1 else 0
                cropBefore.set(crop)
                last = p
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = p.x - last.x
                val dy = p.y - last.y
                val W = base.width.toFloat()
                val H = base.height.toFloat()
                if (cropDrag == 1) {
                    val mx = dx.coerceIn(-crop.left, W - crop.right)
                    val my = dy.coerceIn(-crop.top, H - crop.bottom)
                    crop.offset(mx, my)
                } else if (cropDrag != 0) {
                    if (cropDrag and 2 != 0) crop.left = p.x.coerceIn(0f, crop.right - minSize)
                    if (cropDrag and 8 != 0) crop.right = p.x.coerceIn(crop.left + minSize, W)
                    if (cropDrag and 4 != 0) crop.top = p.y.coerceIn(0f, crop.bottom - minSize)
                    if (cropDrag and 16 != 0) crop.bottom = p.y.coerceIn(crop.top + minSize, H)
                }
                last = p
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (cropDrag != 0 && cropBefore != crop) undoStack.add(Undo.Crop(RectF(cropBefore)))
                cropDrag = 0
            }
        }
        return true
    }

    /** 그린 도형까지 합치고 자르기 틀대로 자른 사진 */
    fun render(): Bitmap? {
        val r = android.graphics.Rect(
            crop.left.toInt().coerceAtLeast(0), crop.top.toInt().coerceAtLeast(0),
            crop.right.toInt().coerceAtMost(base.width), crop.bottom.toInt().coerceAtMost(base.height)
        )
        if (r.width() < 2 || r.height() < 2) return null
        val out = runCatching { Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        val c = Canvas(out)
        c.translate(-r.left.toFloat(), -r.top.toFloat())
        c.drawBitmap(base, 0f, 0f, bmpPaint)
        for (s in shapes) drawShape(c, s)
        return out
    }

    /** ✂ 적용: 틀대로 잘라 그 사진으로 이어서 편집 (그린 도형은 사진에 합침, 되돌리기 가능) */
    fun applyCrop(): Int {
        if (isFull()) return 0
        val cut = render() ?: return -1
        undoStack.add(Undo.Apply(base, ArrayList(shapes), RectF(crop)))
        base = cut
        shapes.clear()
        crop.set(0f, 0f, base.width.toFloat(), base.height.toFloat())
        layoutImage()
        invalidate()
        return 1
    }

    fun undo(): Boolean {
        val u = undoStack.removeLastOrNull() ?: return false
        when (u) {
            is Undo.AddShape -> if (shapes.isNotEmpty()) shapes.removeAt(shapes.size - 1)
            is Undo.Crop -> crop.set(u.prev)
            is Undo.Apply -> {
                base = u.prevBase
                shapes.clear(); shapes.addAll(u.prevShapes)
                crop.set(u.prevCrop)
                layoutImage()
            }
        }
        invalidate()
        return true
    }
}
