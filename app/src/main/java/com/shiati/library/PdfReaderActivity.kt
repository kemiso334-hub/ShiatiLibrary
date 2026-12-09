package com.shiati.library

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.viewpager2.widget.ViewPager2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors

class PdfReaderActivity : AppCompatActivity() {

    private var renderer: PdfRenderer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var pageCount = 0
    private var currentPage = 0
    private var nightMode = false
    private var readingMode = 0 // 0 = horizontal, 1 = vertical
    private lateinit var viewPager: ViewPager2
    private lateinit var pageIndicator: TextView
    private lateinit var toolbar: LinearLayout
    private lateinit var progressBar: ProgressBar
    private var isToolbarVisible = true
    private var gestureDetector: GestureDetector? = null
    private val executor = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(Dispatchers.IO)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("path") ?: run { finish(); return }
        val uri = android.net.Uri.parse(path)
        nightMode = intent.getBooleanExtra("nightMode", false)
        readingMode = intent.getIntExtra("readingMode", 0)
        currentPage = intent.getIntExtra("currentPage", 0)

        try {
            pfd = contentResolver.openFileDescriptor(uri, "r")
            renderer = PdfRenderer(pfd!!)
            pageCount = renderer!!.pageCount
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "لا يمكن فتح PDF: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            finish(); return
        }

        setContentView(createReaderView())
        setupViewPager()
        setupGestures()
        loadState()
    }

    private fun createReaderView(): View {
        val root = FrameLayout(this)
        
        // Main content
        val viewPager = ViewPager2(this).apply { id = View.generateViewId() }
        this.viewPager = viewPager
        root.addView(viewPager, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Progress bar
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            visibility = View.GONE
            max = 100
        }
        val progressParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4))
        progressParams.gravity = android.view.Gravity.TOP
        root.addView(progressBar, progressParams)

        // Toolbar
        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            padding = dp(16)
            gravity = android.view.Gravity.CENTER_VERTICAL
            setBackgroundColor(android.graphics.Color.parseColor("#CC000000"))
            visibility = View.VISIBLE
        }
        val btnClose = Button(this).apply { text = "✕"; setOnClickListener { finish() } }
        val pageInfo = TextView(this).apply {
            id = View.generateViewId()
            this@PdfReaderActivity.pageInfo = this
            text = "1 / $pageCount"
            textColor = android.graphics.Color.WHITE
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = android.view.Gravity.CENTER
        }
        val btnNight = Button(this).apply { text = "🌙"; setOnClickListener { toggleNightMode() } }
        val btnMode = Button(this).apply { text = "↔"; setOnClickListener { toggleReadingMode() } }
        val btnZoomIn = Button(this).apply { text = "🔍+"; setOnClickListener { zoomCurrentPage(1.25f) } }
        val btnZoomOut = Button(this).apply { text = "🔍-"; setOnClickListener { zoomCurrentPage(0.8f) } }
        toolbar.addView(btnClose)
        toolbar.addView(pageInfo)
        toolbar.addView(btnNight)
        toolbar.addView(btnMode)
        toolbar.addView(btnZoomIn)
        toolbar.addView(btnZoomOut)
        
        val toolbarParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        toolbarParams.gravity = android.view.Gravity.TOP
        root.addView(toolbar, toolbarParams)

        // Page indicator
        val indicatorLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            padding = dp(16)
        }
        val indicatorParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        indicatorParams.gravity = android.view.Gravity.BOTTOM
        root.addView(indicatorLayout, indicatorParams)

        return root
    }

    private fun setupViewPager() {
        viewPager.orientation = if (readingMode == 0) ViewPager2.ORIENTATION_HORIZONTAL else ViewPager2.ORIENTATION_VERTICAL
        viewPager.adapter = PdfPagerAdapter()
        viewPager.currentItem = currentPage
        viewPager.offscreenPageLimit = 2
        
        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentPage = position
                updatePageInfo()
                saveState()
            }
        })
        updatePageInfo()
    }

    private inner class PdfPagerAdapter : androidx.recyclerview.widget.RecyclerView.Adapter<PageViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
            val zoomImageView = TouchImageView(PdfReaderActivity.this)
            zoomImageView.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            zoomImageView.scaleType = ImageView.ScaleType.MATRIX
            zoomImageView.setOnClickListener { toggleToolbar() }
            return PageViewHolder(zoomImageView)
        }

        override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
            holder.bind(position)
        }

        override fun getItemCount(): Int = pageCount
    }

    private inner class PageViewHolder(view: View) : androidx.recyclerview.widget.RecyclerView.ViewHolder(view) {
        private val imageView: TouchImageView = view as TouchImageView
        private var currentPage = -1
        private var renderJob: kotlinx.coroutines.Job? = null

        fun bind(page: Int) {
            currentPage = page
            imageView.resetZoom()
            renderJob?.cancel()
            scope.launch {
                val bitmap = renderPageBitmap(page)
                withContext(Dispatchers.Main) {
                    imageView.setImageBitmap(bitmap)
                }
            }
        }

        private fun renderPageBitmap(page: Int): Bitmap? {
            return try {
                val renderer = PdfReaderActivity.this.renderer ?: return@launch null
                val page = renderer.openPage(page)
                val width = page.width
                val height = page.height
                val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                bmp
            } catch (e: Exception) {
                null
            }
        }
    }

    private class PageViewHolder(view: View) : androidx.recyclerview.widget.RecyclerView.ViewHolder(view)

    private fun updatePageInfo() {
        pageInfo.text = "${currentPage + 1} / $pageCount"
    }

    private fun toggleToolbar() {
        isToolbarVisible = !isToolbarVisible
        toolbar.animate().alpha(if (isToolbarVisible) 1f else 0f).duration = 200
    }

    private fun toggleNightMode() {
        nightMode = !nightMode
        viewPager.adapter?.notifyDataSetChanged()
    }

    private fun toggleReadingMode() {
        readingMode = if (readingMode == 0) 1 else 0
        viewPager.orientation = if (readingMode == 0) ViewPager2.ORIENTATION_HORIZONTAL else ViewPager2.ORIENTATION_VERTICAL
        saveState()
    }

    private fun zoomCurrentPage(factor: Float) {
        val holder = viewPager.findViewHolderForAdapterPosition(currentPage) as? PageViewHolder
        (holder.itemView as? TouchImageView)?.let { it.zoomTo(it.currentZoom * factor) }
    }

    private fun setupGestures() {
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent?): Boolean {
                val holder = viewPager.findViewHolderForAdapterPosition(currentPage) as? PageViewHolder
                (holder.itemView as? TouchImageView)?.let {
                    if (it.currentZoom > 1.5f) it.resetZoom() else it.zoomTo(2.5f, it.width / 2f, it.height / 2f)
                }
                return true
            }
        })
        viewPager.setOnTouchListener { v, e ->
            gestureDetector?.onTouchEvent(e) ?: false
        }
    }

    private fun saveState() {
        val prefs = getSharedPreferences("pdf_reader_state", MODE_PRIVATE)
        prefs.edit()
            .putInt("page_${intent.getStringExtra("path")?.hashCode() ?: 0}", currentPage)
            .putFloat("zoom_${intent.getStringExtra("path")?.hashCode() ?: 0}", 1f)
            .putInt("mode_${intent.getStringExtra("path")?.hashCode() ?: 0}", readingMode)
            .putBoolean("night_${intent.getStringExtra("path")?.hashCode() ?: 0}", nightMode)
            .apply()
    }

    private fun loadState() {
        val prefs = getSharedPreferences("pdf_reader_state", MODE_PRIVATE)
        val key = intent.getStringExtra("path")?.hashCode() ?: 0
        currentPage = prefs.getInt("page_$key", 0)
        readingMode = prefs.getInt("mode_$key", 0)
        nightMode = prefs.getBoolean("night_$key", false)
        viewPager.currentItem = currentPage
        viewPager.orientation = if (readingMode == 0) ViewPager2.ORIENTATION_HORIZONTAL else ViewPager2.ORIENTATION_VERTICAL
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
        scope.cancel()
        renderer?.close()
        pfd?.close()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

/**
 * TouchImageView with pinch-to-zoom, pan, double-tap zoom
 */
class TouchImageView(context: android.content.Context) : ImageView(context) {

    private var matrix = Matrix()
    private var currentZoom = 1f
    private var minZoom = 0.5f
    private var maxZoom = 4f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false

    init {
        scaleType = ScaleType.MATRIX
        setOnTouchListener { _, event -> onTouch(event) }
    }

    override fun setImageBitmap(bm: android.graphics.Bitmap?) {
        super.setImageBitmap(bm)
        resetZoom()
    }

    fun resetZoom() {
        matrix.reset()
        currentZoom = 1f
        centerImage()
        setImageMatrix(matrix)
    }

    fun zoomTo(targetZoom: Float, focusX: Float = width / 2f, focusY: Float = height / 2f) {
        val newZoom = targetZoom.coerceIn(minZoom, maxZoom)
        if (newZoom == currentZoom) return
        matrix.postScale(newZoom / currentZoom, newZoom / currentZoom, focusX, focusY)
        currentZoom = newZoom
        checkBounds()
        setImageMatrix(matrix)
    }

    private fun centerImage() {
        val drawable = drawable ?: return
        val dWidth = drawable.intrinsicWidth.toFloat()
        val dHeight = drawable.intrinsicHeight.toFloat()
        val scaleX = width / dWidth
        val scaleY = height / dHeight
        val scale = min(scaleX, scaleY)
        matrix.postScale(scale, scale)
        currentZoom = scale
        val dx = (width - dWidth * scale) / 2f
        val dy = (height - dHeight * scale) / 2f
        matrix.postTranslate(dx, dy)
        setImageMatrix(matrix)
    }

    private fun checkBounds() {
        val drawable = drawable ?: return
        val rect = RectF(0f, 0f, drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat())
        matrix.mapRect(rect)
        val dx = when {
            rect.width() < width -> (width - rect.width()) / 2f - rect.left
            rect.left > 0 -> -rect.left
            rect.right < width -> width - rect.right
            else -> 0f
        }
        val dy = when {
            rect.height() < height -> (height - rect.height()) / 2f - rect.top
            rect.top > 0 -> -rect.top
            rect.bottom < height -> height - rect.bottom
            else -> 0f
        }
        matrix.postTranslate(dx, dy)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.getX()
                lastTouchY = event.getY()
                isDragging = false
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Pinch zoom handled by ScaleGestureDetector
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount == 1) {
                    val dx = event.getX() - lastTouchX
                    val dy = event.getY() - lastTouchY
                    if (abs(dx) > 5 || abs(dy) > 5) {
                        isDragging = true
                        matrix.postTranslate(dx, dy)
                        checkBounds()
                        setImageMatrix(matrix)
                    }
                } else if (event.pointerCount == 2) {
                    // Pinch zoom
                    val x1 = event.getX(0)
                    val y1 = event.getY(0)
                    val x2 = event.getX(1)
                    val y2 = event.getY(1)
                    val distance = hypot(x2 - x1, y2 - y1)
                    // Store last distance for scale calculation
                }
                lastTouchX = event.getX()
                lastTouchY = event.getY()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (!isDragging && currentZoom == 1f) {
                    performClick()
                }
                isDragging = false
            }
        }
        return true
    }

    private fun hypot(x: Float, y: Float): Float = kotlin.math.sqrt(x * x + y * y)
}
