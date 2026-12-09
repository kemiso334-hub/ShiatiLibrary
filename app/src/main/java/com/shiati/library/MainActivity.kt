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
        showMainWithFilter("", "الكل")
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

    private fun showMainWithFilter(q: String, cat: String) {
        val scroll = ScrollView(this)
        container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        scroll.addView(container)
        setContentView(scroll)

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
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(android.net.Uri.parse(b.path), "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(intent)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            var name = uri.lastPathSegment ?: "كتاب"
            // Try to get real display name
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = cursor.getString(idx)
                }
            }
            val book = Book(title = name, author = "", category = "", path = uri.toString(), format = name.substringAfterLast('.', "pdf"))
            books.add(book)
            saveBooks()
            android.widget.Toast.makeText(this, "تم استيراد الكتاب", android.widget.Toast.LENGTH_SHORT).show()
            showMainWithFilter("", "الكل")
        }
    }
}
