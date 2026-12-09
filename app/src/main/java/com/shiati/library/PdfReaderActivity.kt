package com.shiati.library

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class PdfReaderActivity : AppCompatActivity() {
    private var renderer: PdfRenderer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var currentPage = 0
    private var pageCount = 0
    private lateinit var imageView: ImageView
    private lateinit var pageInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("path") ?: run { finish(); return }
        val uri = android.net.Uri.parse(path)
        try {
            pfd = contentResolver.openFileDescriptor(uri, "r")
            renderer = PdfRenderer(pfd!!)
            pageCount = renderer!!.pageCount
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "لا يمكن فتح PDF: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            finish(); return
        }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(layout) }
        setContentView(scroll)

        pageInfo = TextView(this).apply { text = "صفحة 1 / $pageCount"; gravity = android.view.Gravity.CENTER }
        layout.addView(pageInfo)
        imageView = ImageView(this).apply { adjustViewBounds = true }
        layout.addView(imageView)

        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnPrev = Button(this).apply { text = "◀" }
        val btnNext = Button(this).apply { text = "▶" }
        btnPrev.setOnClickListener { if (currentPage > 0) { currentPage--; renderPage() } }
        btnNext.setOnClickListener { if (currentPage < pageCount - 1) { currentPage++; renderPage() } }
        nav.addView(btnPrev); nav.addView(btnNext)
        layout.addView(nav)

        val btnClose = Button(this).apply { text = "إغلاق" }
        btnClose.setOnClickListener { finish() }
        layout.addView(btnClose)

        renderPage()
    }

    private fun renderPage() {
        val r = renderer ?: return
        val page = r.openPage(currentPage)
        val bmp = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        page.close()
        imageView.setImageBitmap(bmp)
        pageInfo.text = "صفحة ${currentPage + 1} / $pageCount"
    }

    override fun onDestroy() {
        super.onDestroy()
        renderer?.close()
        pfd?.close()
    }
}
EOF
echo done
