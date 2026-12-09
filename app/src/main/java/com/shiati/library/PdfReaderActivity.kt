package com.shiati.library

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.viewpager2.widget.ViewPager2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.Executors

class PdfReaderActivity : AppCompatActivity() {

    private var renderer: PdfRenderer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var pageCount = 0
    private var currentPage = 0
    private var nightMode = false
    private var readingMode = 0 // 0 = horizontal (pager), 1 = vertical (scroll), 2 = single page
    private lateinit var viewPager: ViewPager2
    private lateinit var verticalScrollView: android.widget.ScrollView
    private lateinit var verticalContainer: LinearLayout
    private lateinit var pageIndicator: TextView
    private lateinit var toolbar: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var zoomIndicator: TextView
    private lateinit var modeButton: Button
    private lateinit var nightButton: Button
    private lateinit var shareButton: Button
    private lateinit var closeButton: Button
    private var isToolbarVisible = true
    private val executor = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(Dispatchers.IO)
    private var filePath: String = ""
    private var fileName: String = ""
    private lateinit var prefs: SharedPreferences
    private var lastZoom = 1f
    private var lastScrollY = 0
    private var toolbarHideRunnable: Runnable? = null
    private val pageRenderCache = mutableMapOf<Int, Bitmap>()
    private val maxCacheSize = 5
    private var isRendering = false
    private lateinit var dotsContainer: LinearLayout
    private lateinit var contentFrame: FrameLayout
    private lateinit var singlePageContainer: FrameLayout
    private lateinit var rootView: FrameLayout
    private val rendererMutex = Mutex()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("pdf_reader_prefs", Context.MODE_PRIVATE)
        nightMode = prefs.getBoolean("night_mode", false)
        readingMode = prefs.getInt("reading_mode", 0)

        filePath = intent.getStringExtra("path") ?: return
        fileName = intent.getStringExtra("name") ?: File(filePath).name

        // Restore state
        currentPage = prefs.getInt("last_page_${filePath.hashCode()}", 0)
        lastZoom = prefs.getFloat("last_zoom_${filePath.hashCode()}", 1f)
        lastScrollY = prefs.getInt("last_scroll_${filePath.hashCode()}", 0)

        setupUI()
        openPdf()
    }

    private fun setupUI() {
        rootView = FrameLayout(this)

        // Main content area
        contentFrame = FrameLayout(this)
        rootView.addView(contentFrame, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // Toolbar (top)
        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            gravity = android.view.Gravity.CENTER_VERTICAL
            setBackgroundColor(android.graphics.Color.parseColor("#CC000000"))
            visibility = View.VISIBLE
        }

        closeButton = Button(this).apply {
            text = "✕"
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setOnClickListener { finish() }
        }
        toolbar.addView(closeButton, LinearLayout.LayoutParams(dp(48), dp(48)))

        pageIndicator = TextView(this).apply {
            text = "1 / 1"
            textSize = 16f
            setTextColor(android.graphics.Color.WHITE)
            gravity = android.view.Gravity.CENTER
        }
        toolbar.addView(pageIndicator, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        zoomIndicator = TextView(this).apply {
            text = "100%"
            textSize = 14f
            setTextColor(android.graphics.Color.WHITE)
            setPadding(dp(12), 0, dp(12), 0)
        }
        toolbar.addView(zoomIndicator)

        modeButton = Button(this).apply {
            text = when (readingMode) { 0 -> "📖" 1 -> "📜" 2 -> "📄" else -> "📖" }
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setOnClickListener { cycleReadingMode() }
        }
        toolbar.addView(modeButton, LinearLayout.LayoutParams(dp(48), dp(48)))

        nightButton = Button(this).apply {
            text = if (nightMode) "☀️" else "🌙"
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setOnClickListener { toggleNightMode() }
        }
        toolbar.addView(nightButton, LinearLayout.LayoutParams(dp(48), dp(48)))

        shareButton = Button(this).apply {
            text = "⤴️"
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setOnClickListener { sharePdf() }
        }
        toolbar.addView(shareButton, LinearLayout.LayoutParams(dp(48), dp(48)))

        val toolbarParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = android.view.Gravity.TOP }
        rootView.addView(toolbar, toolbarParams)

        // Progress bar (bottom)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            setPadding(dp(24), 0, dp(24), dp(24))
        }
        val progressParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = android.view.Gravity.BOTTOM }
        rootView.addView(progressBar, progressParams)

        // Page indicator dots (bottom center)
        dotsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        val dotsParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL }
        rootView.addView(dotsContainer, dotsParams)

        setContentView(rootView)
        applyTheme()
        updateDotsIndicator()
    }

    private fun applyTheme() {
        val bgColor = if (nightMode) 0xFF1A1A1A.toInt() else 0xFFF5F0E8.toInt()
        val textColor = if (nightMode) 0xFFFFFFFF.toInt() else 0xFF1A1A1A.toInt()
        val toolbarBg = if (nightMode) 0xCC333333.toInt() else 0xCC000000.toInt()

        if (::rootView.isInitialized) {
            rootView.setBackgroundColor(bgColor)
        }
        toolbar.setBackgroundColor(toolbarBg)
        pageIndicator.setTextColor(textColor)
        zoomIndicator.setTextColor(textColor)
        closeButton.setTextColor(if (nightMode) 0xFFFFFFFF.toInt() else 0xFFFFFFFF.toInt())
        modeButton.setTextColor(if (nightMode) 0xFFFFFFFF.toInt() else 0xFFFFFFFF.toInt())
        nightButton.setTextColor(if (nightMode) 0xFFFFFFFF.toInt() else 0xFFFFFFFF.toInt())
        shareButton.setTextColor(if (nightMode) 0xFFFFFFFF.toInt() else 0xFFFFFFFF.toInt())

        // Update page views if they exist
        updatePageViewsTheme()
    }

    private fun updatePageViewsTheme() {
        if (readingMode == 1 && ::verticalContainer.isInitialized) {
            // Vertical scroll mode - only if container is initialized
            for (i in 0 until verticalContainer.childCount) {
                val child = verticalContainer.getChildAt(i)
                if (child is FrameLayout) {
                    for (j in 0 until child.childCount) {
                        val grandChild = child.getChildAt(j)
                        if (grandChild is LinearLayout) {
                            for (k in 0 until grandChild.childCount) {
                                val view = grandChild.getChildAt(k)
                                if (view is ZoomableImageView) {
                                    view.setNightMode(nightMode)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun openPdf() {
        scope.launch {
            try {
                pfd = when {
                    filePath.startsWith("content://") -> {
                        val uri = Uri.parse(filePath)
                        contentResolver.openFileDescriptor(uri, "r")
                    }
                    filePath.startsWith("file://") -> {
                        val uri = Uri.parse(filePath)
                        contentResolver.openFileDescriptor(uri, "r")
                    }
                    else -> {
                        val file = File(filePath)
                        if (file.exists()) {
                            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                        } else {
                            // Try as URI fallback
                            try {
                                val uri = Uri.parse(filePath)
                                contentResolver.openFileDescriptor(uri, "r")
                            } catch (e: Exception) {
                                Log.e("PdfReader", "Failed to open as URI fallback", e)
                                null
                            }
                        }
                    }
                }
                
                if (pfd == null) {
                    throw IllegalStateException("Failed to open PDF file: $filePath")
                }
                
                renderer = PdfRenderer(pfd!!)
                pageCount = renderer!!.pageCount

                runOnUiThread {
                    updatePageIndicator()
                    setupReadingMode()
                    restoreState()
                    startToolbarAutoHide()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@PdfReaderActivity, "خطأ في فتح PDF: ${e.message}", Toast.LENGTH_LONG).show()
                    finish()
                }
                Log.e("PdfReader", "Error opening PDF", e)
            }
        }
    }

    private fun setupReadingMode() {
        contentFrame.removeAllViews()

        when (readingMode) {
            0 -> setupHorizontalPager()
            1 -> setupVerticalScroll()
            2 -> setupSinglePage()
        }
    }

    private fun setupHorizontalPager() {
        viewPager = ViewPager2(this).apply {
            orientation = ViewPager2.ORIENTATION_HORIZONTAL
            offscreenPageLimit = 2
        }

        val adapter = PdfPagerAdapter()
        viewPager.adapter = adapter
        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentPage = position
                updatePageIndicator()
                updateZoomIndicator()
                saveState()
            }
        })

        contentFrame.addView(viewPager, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // Set current page without animation initially
        viewPager.setCurrentItem(currentPage, false)
    }

    private fun setupVerticalScroll() {
        verticalScrollView = android.widget.ScrollView(this).apply {
            isFillViewport = false
            setOnTouchListener { _, event ->
                handleVerticalTouch(event)
                false
            }
        }

        verticalContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        // Pre-render all pages for vertical scroll
        renderAllPagesVertical()

        verticalScrollView.addView(verticalContainer)
        contentFrame.addView(verticalScrollView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // Restore scroll position
        verticalScrollView.post {
            verticalScrollView.scrollTo(0, lastScrollY)
        }
    }

    private fun setupSinglePage() {
        singlePageContainer = FrameLayout(this)
        contentFrame.addView(singlePageContainer, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        renderSinglePage(singlePageContainer, currentPage)
    }

    private fun renderAllPagesVertical() {
        if (renderer == null) return
        isRendering = true
        progressBar.visibility = View.VISIBLE
        progressBar.max = pageCount
        progressBar.progress = 0

        scope.launch {
            for (i in 0 until pageCount) {
              try {
                val bitmap = rendererMutex.withLock {
                    val page = renderer!!.openPage(i)
                    val width = page.width
                    val height = page.height
                    val scale = calculateOptimalScale(width, height)
                    val bmp = Bitmap.createBitmap(
                        (width * scale).toInt(),
                        (height * scale).toInt(),
                        Bitmap.Config.ARGB_8888
                    )
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()
                    bmp
                }

                // Apply night mode filter if needed
                val finalBitmap = if (nightMode) applyNightModeFilter(bitmap) else bitmap

                runOnUiThread {
                    addPageToVerticalContainer(i, finalBitmap)
                    progressBar.progress = i + 1
                }
              } catch (e: Exception) {
                Log.e("PdfReader", "Failed to render page $i (vertical)", e)
              }
            }
            runOnUiThread {
                isRendering = false
                progressBar.visibility = View.GONE
                updateDotsIndicator()
            }
        }
    }

    private fun addPageToVerticalContainer(pageIndex: Int, bitmap: Bitmap) {
        val pageFrame = FrameLayout(this).apply {
            setPadding(0, 0, 0, dp(24))
            tag = pageIndex
        }

        val imageView = ZoomableImageView(this).apply {
            setImageBitmap(bitmap)
            setNightMode(nightMode)
            maxZoom = 4f
            minZoom = 0.5f
            setOnTapListener { toggleToolbar() }
        }

        val pageLabel = TextView(this).apply {
            text = "${pageIndex + 1} / $pageCount"
            textSize = 12f
            setTextColor(if (nightMode) 0xFFCCCCCC.toInt() else 0xFF666666.toInt())
            gravity = android.view.Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }

        val pageLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
        }
        pageLayout.addView(imageView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        pageLayout.addView(pageLabel)

        pageFrame.addView(pageLayout)
        verticalContainer.addView(pageFrame)
    }

    private fun renderSinglePage(container: FrameLayout, pageIndex: Int) {
        if (renderer == null || pageIndex < 0 || pageIndex >= pageCount) return

        container.removeAllViews()

        scope.launch {
          try {
            val bitmap = rendererMutex.withLock {
                val page = renderer!!.openPage(pageIndex)
                val width = page.width
                val height = page.height
                val scale = calculateOptimalScale(width, height)
                val bmp = Bitmap.createBitmap(
                    (width * scale).toInt(),
                    (height * scale).toInt(),
                    Bitmap.Config.ARGB_8888
                )
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                bmp
            }

            val finalBitmap = if (nightMode) applyNightModeFilter(bitmap) else bitmap

            runOnUiThread {
                val imageView = ZoomableImageView(this@PdfReaderActivity).apply {
                    setImageBitmap(finalBitmap)
                    setNightMode(nightMode)
                    maxZoom = 4f
                    minZoom = 0.5f
                    setOnTapListener { toggleToolbar() }
                }
                container.addView(imageView, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                ))
            }
          } catch (e: Exception) {
            Log.e("PdfReader", "Failed to render single page $pageIndex", e)
          }
        }
    }

    private inner class PdfPagerAdapter : androidx.recyclerview.widget.RecyclerView.Adapter<PdfPagerAdapter.PageViewHolder>() {

        inner class PageViewHolder(view: View) : androidx.recyclerview.widget.RecyclerView.ViewHolder(view)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
            val frame = FrameLayout(parent.context).apply {
                // ViewPager2 REQUIRES pages to fill it entirely (MATCH_PARENT x MATCH_PARENT).
                // Without this, LinearLayoutManager (via generated WRAP_CONTENT width params)
                // throws IllegalStateException "Pages must fill the whole ViewPager2" during layout.
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            val imageView = ZoomableImageView(parent.context).apply {
                maxZoom = 4f
                minZoom = 0.5f
                setOnTapListener { toggleToolbar() }
            }
            frame.addView(imageView, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            return PageViewHolder(frame)
        }

        override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
            val frame = holder.itemView as FrameLayout
            val imageView = frame.getChildAt(0) as ZoomableImageView

            // Check cache first
            pageRenderCache[position]?.let { cached ->
                imageView.setImageBitmap(cached)
                return
            }

            // Render page
            scope.launch {
                try {
                    if (renderer == null) return@launch
                    val bitmap = rendererMutex.withLock {
                    val page = renderer!!.openPage(position)
                    val width = page.width
                    val height = page.height
                    val scale = calculateOptimalScale(width, height)
                    val bmp = Bitmap.createBitmap(
                        (width * scale).toInt(),
                        (height * scale).toInt(),
                        Bitmap.Config.ARGB_8888
                    )
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()
                    bmp
                }

                val finalBitmap = if (nightMode) applyNightModeFilter(bitmap) else bitmap

                runOnUiThread {
                    imageView.setImageBitmap(finalBitmap)
                    // Cache management
                    if (pageRenderCache.size >= maxCacheSize) {
                        val keysToRemove = pageRenderCache.keys.take(pageRenderCache.size - maxCacheSize + 1).toList()
                        keysToRemove.forEach { pageRenderCache.remove(it) }
                    }
                    pageRenderCache[position] = finalBitmap
                }
                } catch (e: Exception) {
                    Log.e("PdfReader", "Failed to render page $position", e)
                }
            }
        }

        override fun getItemCount(): Int = pageCount
    }

    private fun calculateOptimalScale(pageWidth: Int, pageHeight: Int): Float {
        val screenWidth = resources.displayMetrics.widthPixels.toFloat()
        val screenHeight = resources.displayMetrics.heightPixels.toFloat()
        val padding = dp(32).toFloat()
        val maxWidth = screenWidth - padding
        val maxHeight = screenHeight - padding - toolbar.height.toFloat() - progressBar.height.toFloat() - dp(50).toFloat()
        return minOf(maxWidth / pageWidth, maxHeight / pageHeight, 2f)
    }

    private fun applyNightModeFilter(bitmap: Bitmap): Bitmap {
        val result = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val width = result.width
        val height = result.height
        val pixels = IntArray(width * height)
        result.getPixels(pixels, 0, width, 0, 0, width, height)
        for (i in pixels.indices) {
            val color = pixels[i]
            val r = 255 - (color shr 16 and 0xFF)
            val g = 255 - (color shr 8 and 0xFF)
            val b = 255 - (color and 0xFF)
            pixels[i] = (color and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
        result.setPixels(pixels, 0, width, 0, 0, width, height)
        return result
    }

    private fun updatePageIndicator() {
        pageIndicator.text = "${currentPage + 1} / $pageCount"
        updateDotsIndicator()
    }

    private fun updateZoomIndicator() {
        // Will be updated by the current page's ZoomableImageView
    }

    fun updateZoomIndicatorPublic(scale: Float) {
        zoomIndicator.text = "${(scale * 100).toInt()}%"
    }

    private fun updateDotsIndicator() {
        dotsContainer.removeAllViews()

        val maxDots = 10
        val startPage = if (pageCount <= maxDots) 0 else maxOf(0, currentPage - maxDots / 2)
        val endPage = if (pageCount <= maxDots) pageCount else minOf(pageCount, startPage + maxDots)

        for (i in startPage until endPage) {
            val dot = View(this).apply {
                val size = if (i == currentPage) dp(10) else dp(8)
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
                setBackgroundResource(if (i == currentPage) R.drawable.dot_active else R.drawable.dot_inactive)
                setOnClickListener {
                    navigateToPage(i)
                }
            }
            dotsContainer.addView(dot)
        }
    }

    private fun navigateToPage(page: Int) {
        currentPage = page
        when (readingMode) {
            0 -> {
                viewPager.setCurrentItem(page, true)
            }
            1 -> {
                val targetView = verticalContainer.getChildAt(page)
                if (targetView != null) {
                    verticalScrollView.smoothScrollTo(0, targetView.top)
                }
            }
            2 -> {
                renderSinglePage(singlePageContainer, page)
            }
        }
        updatePageIndicator()
        saveState()
    }

    private fun cycleReadingMode() {
        readingMode = (readingMode + 1) % 3
        modeButton.text = when (readingMode) { 0 -> "📖" 1 -> "📜" 2 -> "📄" else -> "📖" }
        setupReadingMode()
        updatePageIndicator()
        saveState()
        Toast.makeText(this, when (readingMode) {
            0 -> "وضع أفقي (تنقل بالصفحات)"
            1 -> "وضع عمودي (تمرير مستمر)"
            2 -> "صفحة واحدة"
            else -> ""
        }, Toast.LENGTH_SHORT).show()
    }

    private fun toggleNightMode() {
        nightMode = !nightMode
        nightButton.text = if (nightMode) "☀️" else "🌙"
        applyTheme()
        // Re-render current view
        when (readingMode) {
            0 -> {
                pageRenderCache.clear()
                viewPager.adapter?.notifyDataSetChanged()
            }
            1 -> {
                verticalContainer.removeAllViews()
                renderAllPagesVertical()
            }
            2 -> {
                singlePageContainer.removeAllViews()
                renderSinglePage(singlePageContainer, currentPage)
            }
        }
        saveState()
    }

    private fun sharePdf() {
        val file = File(filePath)
        val uri = if (file.exists()) {
            androidx.core.content.FileProvider.getUriForFile(this, "com.shiati.library.fileprovider", file)
        } else {
            Uri.parse(filePath)
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "مشاركة $fileName"))
    }

    private fun toggleToolbar() {
        isToolbarVisible = !isToolbarVisible
        animateToolbar()
    }

    private fun animateToolbar() {
        toolbar.animate().cancel()
        val targetAlpha = if (isToolbarVisible) 1f else 0f
        val targetY = if (isToolbarVisible) 0f else -toolbar.height.toFloat()
        toolbar.animate()
            .alpha(targetAlpha)
            .translationY(targetY)
            .setDuration(300)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun startToolbarAutoHide() {
        toolbarHideRunnable = Runnable { hideToolbar() }
        toolbar.postDelayed(toolbarHideRunnable!!, 3000)
    }

    private fun hideToolbar() {
        if (isToolbarVisible) {
            isToolbarVisible = false
            animateToolbar()
        }
    }

    private fun showToolbar() {
        if (!isToolbarVisible) {
            isToolbarVisible = true
            animateToolbar()
        }
        // Reset auto-hide timer
        toolbarHideRunnable?.let { toolbar.removeCallbacks(it) }
        toolbar.postDelayed(toolbarHideRunnable!!, 3000)
    }

    private fun handleVerticalTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isDragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                isDragging = true
                showToolbar()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isDragging) {
                    toggleToolbar()
                }
                lastScrollY = verticalScrollView.scrollY
                saveState()
            }
        }
        return false
    }

    private var isDragging = false

    private fun restoreState() {
        when (readingMode) {
            0 -> {
                if (::viewPager.isInitialized) {
                    viewPager.setCurrentItem(currentPage, false)
                }
            }
            1 -> {
                if (::verticalScrollView.isInitialized) {
                    verticalScrollView.post {
                        verticalScrollView.scrollTo(0, lastScrollY)
                    }
                }
            }
        }
    }

    private fun saveState() {
        prefs.edit().apply {
            putInt("last_page_${filePath.hashCode()}", currentPage)
            putFloat("last_zoom_${filePath.hashCode()}", lastZoom)
            putInt("last_scroll_${filePath.hashCode()}", lastScrollY)
            putBoolean("night_mode", nightMode)
            putInt("reading_mode", readingMode)
            apply()
        }
    }

    override fun onPause() {
        super.onPause()
        saveState()
        toolbarHideRunnable?.let { toolbar.removeCallbacks(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        renderer?.close()
        pfd?.close()
        executor.shutdown()
        scope.coroutineContext.cancel()
        pageRenderCache.clear()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

// Custom Zoomable ImageView with pinch-to-zoom and pan
class ZoomableImageView(context: Context) : androidx.appcompat.widget.AppCompatImageView(context) {

    private val matrix = Matrix()
    private val savedMatrix = Matrix()
    private var mode = 0
    private val startPoint = PointF()
    private var currentScale = 1f
    var minZoom = 0.5f
    var maxZoom = 4f
    private val scaleDetector: ScaleGestureDetector
    private var onTapListener: (() -> Unit)? = null
    private var nightMode = false

    init {
        scaleType = ScaleType.MATRIX
        scaleDetector = ScaleGestureDetector(context, ScaleListener())
        setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            handleTouch(event)
            true
        }
    }

    fun setOnTapListener(listener: () -> Unit) {
        onTapListener = listener
    }

    fun setNightMode(enabled: Boolean) {
        nightMode = enabled
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                savedMatrix.set(matrix)
                startPoint.set(event.x, event.y)
                mode = 1 // DRAG
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    savedMatrix.set(matrix)
                    mode = 2 // ZOOM
                }
            }
            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    1 -> { // DRAG
                        val dx = event.x - startPoint.x
                        val dy = event.y - startPoint.y
                        matrix.set(savedMatrix)
                        matrix.postTranslate(dx, dy)
                        checkBounds()
                    }
                    2 -> { // ZOOM - handled by ScaleGestureDetector
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                mode = 0 // NONE
                if (event.pointerCount == 1) {
                    // Check if it was a tap (not drag)
                    val dx = event.x - startPoint.x
                    val dy = event.y - startPoint.y
                    if (Math.abs(dx) < 10 && Math.abs(dy) < 10) {
                        onTapListener?.invoke()
                    }
                }
            }
        }
        setImageMatrix(matrix)
        currentScale = getScale(matrix)
        return true
    }

    private inner class ScaleListener : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val scaleFactor = detector.scaleFactor
            val focusX = detector.focusX
            val focusY = detector.focusY

            var newScale = currentScale * scaleFactor
            newScale = newScale.coerceIn(minZoom, maxZoom)

            if (newScale != currentScale) {
                matrix.postScale(newScale / currentScale, newScale / currentScale, focusX, focusY)
                checkBounds()
                currentScale = newScale
                setImageMatrix(matrix)
                updateZoomIndicator(newScale)
            }
            return true
        }
    }

    private fun checkBounds() {
        val rect = RectF(0f, 0f, (drawable?.intrinsicWidth ?: 0).toFloat(), (drawable?.intrinsicHeight ?: 0).toFloat())
        matrix.mapRect(rect)

        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()

        var dx = 0f
        var dy = 0f

        if (rect.width() < viewWidth) {
            dx = (viewWidth - rect.width()) / 2 - rect.left
        } else {
            if (rect.left > 0) dx = -rect.left
            else if (rect.right < viewWidth) dx = viewWidth - rect.right
        }

        if (rect.height() < viewHeight) {
            dy = (viewHeight - rect.height()) / 2 - rect.top
        } else {
            if (rect.top > 0) dy = -rect.top
            else if (rect.bottom < viewHeight) dy = viewHeight - rect.bottom
        }

        matrix.postTranslate(dx, dy)
    }

    private fun getScale(m: Matrix): Float {
        val values = FloatArray(9)
        m.getValues(values)
        return values[Matrix.MSCALE_X]
    }

    private fun updateZoomIndicator(scale: Float) {
        (context as? PdfReaderActivity)?.runOnUiThread {
            (context as? PdfReaderActivity)?.updateZoomIndicatorPublic(scale)
        }
    }

    private var pendingBitmap: Bitmap? = null

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        pendingBitmap = bm
        matrix.reset()
        currentScale = 1f
        // Center now if layout size is known; otherwise onSizeChanged() centers
        // once the view is laid out. (At bind time width/height are usually 0,
        // which would otherwise produce a degenerate 0-scale matrix -> blank page.)
        if (bm != null && width > 0 && height > 0) {
            centerBitmap(bm)
        }
        setImageMatrix(matrix)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            val bm = pendingBitmap
            if (bm != null && currentScale == 1f) {
                centerBitmap(bm)
                setImageMatrix(matrix)
            }
        }
    }

    private fun centerBitmap(bitmap: Bitmap) {
        matrix.reset()
        currentScale = 1f
        val scale = minOf(
            width.toFloat() / bitmap.width,
            height.toFloat() / bitmap.height,
            1f
        )
        matrix.postScale(scale, scale)
        matrix.postTranslate(
            (width - bitmap.width * scale) / 2f,
            (height - bitmap.height * scale) / 2f
        )
        currentScale = scale
    }
}
