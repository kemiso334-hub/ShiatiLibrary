package com.shiati.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var prefs: android.content.SharedPreferences
    private val books = mutableListOf<Book>()
    private lateinit var container: LinearLayout

    data class Book(val title: String, val author: String, val category: String, val path: String, val format: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("shiati_prefs", Context.MODE_PRIVATE)
        loadBooks()
        showMain()
    }

    private fun loadBooks() {
        books.clear()
        val saved = prefs.getStringSet("books", emptySet()) ?: emptySet()
        saved.forEach { entry ->
            val parts = entry.split("|")
            if (parts.size >= 5) books.add(Book(parts[0], parts[1], parts[2], parts[3], parts[4]))
        }
    }

    private fun saveBooks() {
        val set = books.map { "${it.title}|${it.author}|${it.category}|${it.path}|${it.format}" }.toSet()
        prefs.edit().putStringSet("books", set).apply()
    }

    private fun showMain() {
        container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        val scroll = ScrollView(this).apply { addView(container) }
        setContentView(scroll)

        container.addView(TextView(this).apply { text = "مكتبة شيعتي"; textSize = 28f; gravity = android.view.Gravity.CENTER })

        val search = EditText(this).apply { hint = "بحث: عنوان أو مؤلف" }
        container.addView(search)

        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cats = listOf("الكل") + books.map { it.category }.distinct().filter { it.isNotEmpty() }
        cats.forEach { c ->
            filterRow.addView(Button(this).apply { text = c; setOnClickListener { showFiltered(search.text.toString(), c) } })
        }
        container.addView(filterRow)

        val btnImport = Button(this).apply { text = "استيراد كتاب" }
        btnImport.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
            startActivityForResult(intent, 1001)
        }
        container.addView(btnImport)

        showFiltered("", "الكل")
    }

    private fun showFiltered(q: String, cat: String) {
        // remove previous list (keep header controls) — simpler: rebuild
        // Rebuild entire view
        showMainWithFilter(q, cat)
    }

    private fun showMainWithFilter(q: String, cat: String) {
        container.removeAllViews()
        container.addView(TextView(this).apply { text = "مكتبة شيعتي"; textSize = 28f; gravity = android.view.Gravity.CENTER })
        val search = EditText(this).apply { hint = "بحث: عنوان أو مؤلف"; setText(q) }
        container.addView(search)
        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cats = listOf("الكل") + books.map { it.category }.distinct().filter { it.isNotEmpty() }
        cats.forEach { c ->
            filterRow.addView(Button(this).apply { text = c; setOnClickListener { showMainWithFilter(search.text.toString(), c) } })
        }
        container.addView(filterRow)
        val btnImport = Button(this).apply { text = "استيراد كتاب" }
        btnImport.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
            startActivityForResult(intent, 1001)
        }
        container.addView(btnImport)

        val filtered = books.filter { b ->
            (q.isBlank() || b.title.contains(q, true) || b.author.contains(q, true)) &&
            (cat == "الكل" || b.category == cat)
        }
        filtered.forEach { b ->
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 8, 12, 8) }
            card.addView(TextView(this).apply { text = b.title; textSize = 18f })
            if (b.author.isNotEmpty()) card.addView(TextView(this).apply { text = "المؤلف: ${b.author}" })
            if (b.category.isNotEmpty()) card.addView(TextView(this).apply { text = "القسم: ${b.category}" })
            card.addView(TextView(this).apply { text = "الصيغة: ${b.format}" })
            val btnOpen = Button(this).apply { text = "فتح" }
            btnOpen.setOnClickListener { openBook(b) }
            card.addView(btnOpen)
            container.addView(card)
        }
        if (filtered.isEmpty()) container.addView(TextView(this).apply { text = "لا توجد كتب. استورد كتباً من جهازك." })
    }

    private fun openBook(b: Book) {
        if (b.format.equals("pdf", true)) {
            // open with external viewer
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(android.net.Uri.parse(b.path), "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } else {
            Toast.makeText(this, "صيغة غير مدعومة للقراءة: ${b.format}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val name = uri.lastPathSegment ?: "كتاب"
            val book = Book(title = name, author = "", category = "", path = uri.toString(), format = name.substringAfterLast('.', "pdf"))
            books.add(book)
            saveBooks()
            Toast.makeText(this, "تم استيراد الكتاب", Toast.LENGTH_SHORT).show()
            showMainWithFilter("", "الكل")
        }
    }
}
EOF
echo done
