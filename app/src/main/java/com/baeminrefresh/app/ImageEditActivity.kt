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
 * 캡쳐한 사진 편집(1.48.0): 자르기, 네모·원·타원·밑줄·직선·펜, 색·굵기 조절, 되돌리기, 저장(새 파일)·공유.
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        srcUri = intent.data
        val bmp = srcUri?.let { loadBitmap(it) }
        if (bmp == null) {
            Toast.makeText(this, "사진을 열지 못했어요", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        canvasView = EditCanvasView(this, bmp)
        canvasView.color = sp.getInt("color", COLORS[0])
        canvasView.strokeDp = sp.getInt("width", 4).toFloat()
        canvasView.onChanged = { updateCropBar() }
        setContentView(buildUi())
        selectTool(Tool.values().getOrElse(sp.getInt("tool", Tool.RECT.ordinal)) { Tool.RECT }.let { if (it == Tool.CROP) Tool.RECT else it })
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

        // 자르기 중일 때만 보이는 줄
        cropBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(2))
            visibility = View.GONE
            addView(barButton("취소") { selectTool(lastDrawTool) })
            addView(barButton("전체") { canvasView.resetCrop() })
            addView(barButton("✂ 자르기 적용", accent = true) {
                if (canvasView.applyCrop()) selectTool(lastDrawTool) else toast("자를 영역이 너무 작아요")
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

    private var lastDrawTool = Tool.RECT

    private fun selectTool(t: Tool) {
        if (t != Tool.CROP) {
            lastDrawTool = t
            sp.edit().putInt("tool", t.ordinal).apply()
        }
        canvasView.tool = t
        for ((tool, v) in toolViews) {
            v.background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (tool == t) 0xFF2AC1BC.toInt() else 0xFF2A3034.toInt())
            }
        }
        updateCropBar()
    }

    private fun updateCropBar() {
        val crop = canvasView.tool == Tool.CROP
        cropBar.visibility = if (crop) View.VISIBLE else View.GONE
        toolPanel.alpha = if (crop) 0.5f else 1f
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
        if (canvasView.tool == Tool.CROP) { selectTool(lastDrawTool); return } // 자르기 중이면 자르기만 취소
        if (!canvasView.hasChanges()) { finish(); return }
        AlertDialog.Builder(this)
            .setMessage("편집한 내용을 저장하지 않고 닫을까요?")
            .setPositiveButton("닫기") { _, _ -> finish() }
            .setNegativeButton("계속 편집", null)
            .show()
    }

    private fun save(share: Boolean) {
        if (canvasView.tool == Tool.CROP) { toast("먼저 '자르기 적용' 또는 '취소'를 눌러 주세요"); return }
        val out = canvasView.render()
        val png = Prefs(this).mediaQuality == Prefs.QUALITY_HIGH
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
                if (png) out.compress(Bitmap.CompressFormat.PNG, 100, os) else out.compress(Bitmap.CompressFormat.JPEG, 90, os)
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
            toast("편집본을 저장했어요 (원본은 그대로)")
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
        RECT("▭ 네모"), CIRCLE("◯ 원"), OVAL("⬭ 타원"), UNDERLINE("＿ 밑줄"),
        LINE("╱ 직선"), ARROW("➜ 화살표"), PEN("✎ 펜"), CROP("✂ 자르기")
    }

    companion object {
        const val MAX_WIDTH = 40
        val COLORS = intArrayOf(
            0xFFE53935.toInt(), 0xFFFF9800.toInt(), 0xFFFFEB3B.toInt(), 0xFF43A047.toInt(),
            0xFF1E88E5.toInt(), 0xFF8E24AA.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt()
        )

        fun open(ctx: Context, uri: Uri) {
            val i = Intent(ctx, ImageEditActivity::class.java).setData(uri)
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
        class Crop(val prevBase: Bitmap, val prevShapes: List<Shape>) : Undo()
    }

    var tool = ImageEditActivity.Tool.RECT
        set(v) {
            field = v
            if (v == ImageEditActivity.Tool.CROP) resetCrop()
            invalidate()
        }
    var color = Color.RED
    /** 굵기(화면 dp 기준). 사진 좌표로는 화면 배율에 맞춰 바꿔 저장한다 */
    var strokeDp = 4f
    var onChanged: (() -> Unit)? = null

    private val shapes = ArrayList<Shape>()
    private val undoStack = ArrayList<Undo>()
    private var savedMark = 0
    private var draft: Shape? = null
    private var start = PointF()
    private var freePath: Path? = null
    private val crop = RectF()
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
        val pad = 12 * density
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
        if (tool == ImageEditActivity.Tool.CROP) drawCrop(c)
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
        cropLine.strokeWidth = 2 * density
        c.drawRect(v, cropLine)
        val hr = 7 * density
        for (x in floatArrayOf(v.left, v.right)) for (y in floatArrayOf(v.top, v.bottom)) c.drawCircle(x, y, hr, handlePaint)
    }

    fun resetCrop() {
        crop.set(0f, 0f, base.width.toFloat(), base.height.toFloat())
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (tool == ImageEditActivity.Tool.CROP) return cropTouch(e)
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
                    onChanged?.invoke()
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
        val touch = 28 * density / scale
        val minSize = 40 * density / scale
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                var m = 0
                if (abs(p.x - crop.left) < touch) m = m or 2
                if (abs(p.x - crop.right) < touch) m = m or 8
                if (abs(p.y - crop.top) < touch) m = m or 4
                if (abs(p.y - crop.bottom) < touch) m = m or 16
                // 모서리 근처가 아니고 안쪽이면 이동
                if (m != 0 && (p.y < crop.top - touch || p.y > crop.bottom + touch || p.x < crop.left - touch || p.x > crop.right + touch)) m = 0
                cropDrag = if (m != 0) m else if (crop.contains(p.x, p.y)) 1 else 0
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
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> cropDrag = 0
        }
        return true
    }

    /** 그린 도형까지 합친 사진 */
    fun render(): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        for (s in shapes) drawShape(c, s)
        return out
    }

    fun applyCrop(): Boolean {
        val r = android.graphics.Rect(crop.left.toInt(), crop.top.toInt(), crop.right.toInt(), crop.bottom.toInt())
        if (r.width() < 8 || r.height() < 8) return false
        if (r.left == 0 && r.top == 0 && r.right >= base.width && r.bottom >= base.height) return true // 그대로
        val flat = render()
        val cut = runCatching { Bitmap.createBitmap(flat, r.left, r.top, r.width(), r.height()) }.getOrNull() ?: return false
        if (cut !== flat) flat.recycle()
        undoStack.add(Undo.Crop(base, ArrayList(shapes)))
        base = if (cut.isMutable) cut else cut.copy(Bitmap.Config.ARGB_8888, true)
        shapes.clear()
        layoutImage()
        invalidate()
        onChanged?.invoke()
        return true
    }

    fun undo(): Boolean {
        val u = undoStack.removeLastOrNull() ?: return false
        when (u) {
            is Undo.AddShape -> if (shapes.isNotEmpty()) shapes.removeAt(shapes.size - 1)
            is Undo.Crop -> {
                base = u.prevBase
                shapes.clear(); shapes.addAll(u.prevShapes)
                layoutImage()
            }
        }
        invalidate()
        onChanged?.invoke()
        return true
    }
}
