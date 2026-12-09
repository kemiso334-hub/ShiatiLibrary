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
    private var showDeleteMode = false
    private val selectedForDelete = mutableSetOf<Book>()
    private var pendingRelink: Book? = null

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

        val btnImport = Button(this).apply { text = "استيراد كتاب/كتب" }
        btnImport.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true) }
            startActivityForResult(intent, 1001)
        }
        container.addView(btnImport)

        val btnExportAll = Button(this).apply { text = "تصدير كل الكتب" }
        btnExportAll.setOnClickListener { exportAll() }
        container.addView(btnExportAll)

        val btnExportDb = Button(this).apply { text = "تصدير قاعدة بيانات" }
        btnExportDb.setOnClickListener { exportDb() }
        container.addView(btnExportDb)

        val btnDeleteMode = Button(this).apply { text = if (showDeleteMode) "إلغاء الحذف" else "وضع الحذف" }
        btnDeleteMode.setOnClickListener { showDeleteMode = !showDeleteMode; selectedForDelete.clear(); showMainWithFilter(q, cat) }
        container.addView(btnDeleteMode)

        if (showDeleteMode) {
            val deleteRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val btnSelectAll = Button(this).apply { text = "تحديد الكل" }
            btnSelectAll.setOnClickListener {
                selectedForDelete.clear()
                val filtered = books.filter { b ->
                    (q.isBlank() || b.title.contains(q, true) || b.author.contains(q, true)) &&
                    (cat == "الكل" || b.category == cat)
                }
                selectedForDelete.addAll(filtered)
                showMainWithFilter(q, cat)
            }
            deleteRow.addView(btnSelectAll)
            val btnDeleteSelected = Button(this).apply { text = "حذف المحدد (${selectedForDelete.size})" }
            btnDeleteSelected.setOnClickListener {
                books.removeAll(selectedForDelete)
                selectedForDelete.clear()
                saveBooks()
                showMainWithFilter(q, cat)
            }
            deleteRow.addView(btnDeleteSelected)
            container.addView(deleteRow)
        }

        val btnImportDb = Button(this).apply { text = "استيراد قاعدة بيانات" }
        btnImportDb.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
            startActivityForResult(intent, 1002)
        }
        container.addView(btnImportDb)

        val filtered = books.filter { b ->
            (q.isBlank() || b.title.contains(q, true) || b.author.contains(q, true)) &&
            (cat == "الكل" || b.category == cat)
        }
        filtered.forEach { b ->
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 8, 12, 8) }
            if (showDeleteMode) {
                val cb = CheckBox(this).apply {
                    isChecked = selectedForDelete.contains(b)
                    setOnCheckedChangeListener { _, isChecked ->
                        if (isChecked) selectedForDelete.add(b) else selectedForDelete.remove(b)
                    }
                }
                card.addView(cb)
            }
            card.addView(TextView(this).apply { text = b.title; textSize = 18f })
            if (b.author.isNotEmpty()) card.addView(TextView(this).apply { text = "المؤلف: ${b.author}" })
            if (b.category.isNotEmpty()) card.addView(TextView(this).apply { text = "القسم: ${b.category}" })
            card.addView(TextView(this).apply { text = "الصيغة: ${b.format}" })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val btnOpen = Button(this).apply { text = "فتح" }
            btnOpen.setOnClickListener { openBook(b) }
            row.addView(btnOpen)
            val btnExport = Button(this).apply { text = "تصدير" }
            btnExport.setOnClickListener {
                try { exportBook(b) } catch (e: Exception) { android.widget.Toast.makeText(this, "فشل: ${e.message}", android.widget.Toast.LENGTH_SHORT).show() }
            }
            row.addView(btnExport)
            val btnDelete = Button(this).apply { text = "حذف" }
            btnDelete.setOnClickListener {
                try {
                    android.app.AlertDialog.Builder(this).setTitle("حذف").setMessage("حذف ${b.title}؟").setPositiveButton("نعم") { _, _ ->
                        books.remove(b)
                        saveBooks()
                        showMainWithFilter(q, cat)
                    }.setNegativeButton("لا", null).show()
                } catch (e: Exception) {
                    android.widget.Toast.makeText(this, "فشل: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            row.addView(btnDelete)
            card.addView(row)
            container.addView(card)
        }
        if (filtered.isEmpty()) container.addView(TextView(this).apply { text = "لا توجد كتب. استورد كتباً من جهازك." })
    }

    private fun openBook(b: Book) {
        // If the stored URI lost its permission (books imported before persistable
        // grants were taken), offer to re-link the file instead of crashing.
        // The book record itself is always preserved.
        if (b.path.startsWith("content://") || b.path.startsWith("file://")) {
            try {
                contentResolver.openFileDescriptor(Uri.parse(b.path), "r")?.close()
            } catch (e: SecurityException) {
                showRelinkDialog(b)
                return
            } catch (e: Exception) {
                android.widget.Toast.makeText(this, "لا يمكن الوصول إلى الملف: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                return
            }
        }
        if (b.format.equals("pdf", true)) {
            try {
                val intent = Intent(this, PdfReaderActivity::class.java).apply { putExtra("path", b.path) }
                startActivity(intent)
            } catch (e: Exception) {
                android.widget.Toast.makeText(this, "فشل فتح الملف: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        } else {
            try {
                val mime = when (b.format.lowercase()) {
                    "doc" -> "application/msword"
                    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                    else -> "*/*"
                }
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(b.path), mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(intent)
            } catch (e: SecurityException) {
                showRelinkDialog(b)
            } catch (e: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(this, "لا يوجد تطبيق لفتح هذا النوع من الملفات", android.widget.Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                android.widget.Toast.makeText(this, "فشل فتح الملف: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showRelinkDialog(b: Book) {
        android.app.AlertDialog.Builder(this)
            .setTitle("انتهت صلاحية الوصول إلى الملف")
            .setMessage("فقد التطبيق صلاحية الوصول إلى ملف \"${b.title}\". بيانات الكتاب محفوظة كما هي — يمكنك إعادة تحديد الملف لربطه بالكتاب من جديد.")
            .setPositiveButton("إعادة تحديد الملف") { _, _ ->
                pendingRelink = b
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
                startActivityForResult(intent, 1003)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun exportBook(b: Book) {
        val uri = if (b.path.startsWith("content://")) {
            Uri.parse(b.path)
        } else if (b.path.startsWith("file://")) {
            Uri.parse(b.path)
        } else {
            val file = File(b.path)
            if (file.exists()) android.net.Uri.fromFile(file) else Uri.parse(b.path)
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, b.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "تصدير ${b.title}"))
    }

    private fun exportAll() {
        val uris = books.mapNotNull { b ->
            if (b.path.startsWith("content://") || b.path.startsWith("file://")) {
                Uri.parse(b.path)
            } else {
                val file = File(b.path)
                if (file.exists()) android.net.Uri.fromFile(file) else null
            }
        }
        if (uris.isEmpty()) {
            android.widget.Toast.makeText(this, "لا توجد ملفات للتصدير", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            putExtra(Intent.EXTRA_SUBJECT, "مكتبة شيعتي")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "تصدير كل الكتب"))
    }

    private fun exportDb() {
        val dbFile = File(filesDir, "shiati_library.db")
        val db = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile.path, null)
        db.execSQL("CREATE TABLE IF NOT EXISTS books (title TEXT, author TEXT, category TEXT, path TEXT, format TEXT)")
        db.execSQL("DELETE FROM books")
        books.forEach { b -> db.execSQL("INSERT INTO books VALUES (?,?,?,?,?)", arrayOf(b.title, b.author, b.category, b.path, b.format)) }
        db.close()
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "com.shiati.library.fileprovider", dbFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "shiati_library.db")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "تصدير قاعدة بيانات"))
    }

    private fun importDb(uri: Uri) {
        try {
            val tmp = File(filesDir, "import_tmp.db")
            contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { output -> input.copyTo(output) } }
            val db = android.database.sqlite.SQLiteDatabase.openDatabase(tmp.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
            val cursor = db.rawQuery("SELECT title,author,category,path,format FROM books", null)
            val booksDir = File(filesDir, "Books")
            booksDir.mkdirs()
            var importedCount = 0
            var failedCount = 0
            while (cursor.moveToNext()) {
                val title = cursor.getString(0) ?: "كتاب"
                val author = cursor.getString(1) ?: ""
                val category = cursor.getString(2) ?: ""
                val oldPath = cursor.getString(3) ?: ""
                val format = cursor.getString(4) ?: "pdf"
                
                var newPath = oldPath
                var copySuccess = true
                
                // Try to copy PDF from old URI to local storage
                if (format.equals("pdf", true) && oldPath.startsWith("content://")) {
                    try {
                        val oldUri = Uri.parse(oldPath)
                        val safeTitle = title.replace(" ", "_").replace("/", "_").replace("\\", "_")
                        val destFile = File(booksDir, "${safeTitle}_${System.currentTimeMillis()}_${importedCount}.pdf")
                        contentResolver.openInputStream(oldUri)?.use { input ->
                            destFile.outputStream().use { output -> input.copyTo(output) }
                        }
                        if (destFile.exists() && destFile.length() > 0) {
                            newPath = destFile.absolutePath
                        } else {
                            copySuccess = false
                            destFile.delete()
                        }
                    } catch (e: Exception) {
                        copySuccess = false
                    }
                } else if (format.equals("pdf", true) && oldPath.startsWith("file://")) {
                    // Already a local file path
                    val file = File(Uri.parse(oldPath).path!!)
                    if (file.exists()) {
                        // Copy to our Books directory for consistency
                        val safeTitle = title.replace(" ", "_").replace("/", "_").replace("\\", "_")
                        val destFile = File(booksDir, "${safeTitle}_${System.currentTimeMillis()}_${importedCount}.pdf")
                        try {
                            file.inputStream().use { input ->
                                destFile.outputStream().use { output -> input.copyTo(output) }
                            }
                            if (destFile.exists() && destFile.length() > 0) {
                                newPath = destFile.absolutePath
                            } else {
                                copySuccess = false
                                destFile.delete()
                            }
                        } catch (e: Exception) {
                            copySuccess = false
                        }
                    } else {
                        copySuccess = false
                    }
                } else if (format.equals("pdf", true) && File(oldPath).exists()) {
                    // Direct file path
                    val file = File(oldPath)
                    val safeTitle = title.replace(" ", "_").replace("/", "_").replace("\\", "_")
                    val destFile = File(booksDir, "${safeTitle}_${System.currentTimeMillis()}_${importedCount}.pdf")
                    try {
                        file.inputStream().use { input ->
                            destFile.outputStream().use { output -> input.copyTo(output) }
                        }
                        if (destFile.exists() && destFile.length() > 0) {
                            newPath = destFile.absolutePath
                        } else {
                            copySuccess = false
                            destFile.delete()
                        }
                    } catch (e: Exception) {
                        copySuccess = false
                    }
                }
                
                if (!copySuccess && format.equals("pdf", true)) {
                    failedCount++
                }
                
                val book = Book(title, author, category, newPath, format)
                books.add(book)
                importedCount++
            }
            cursor.close(); db.close(); tmp.delete()
            saveBooks()
            val msg = if (failedCount > 0) "تم استيراد $importedCount كتاب (فشل نسخ $failedCount ملف PDF)" else "تم استيراد $importedCount كتاب بنجاح"
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
            showMainWithFilter("", "الكل")
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "فشل: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001 && resultCode == RESULT_OK) {
            val uris = mutableListOf<Uri>()
            data?.data?.let { uris.add(it) }
            data?.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
            // Persist the picker grants (respecting the flags the picker returned)
            // so imported books stay accessible after reboot/process death.
            val persistFlags = (data?.flags ?: 0) and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            uris.forEach { uri ->
                if (persistFlags != 0) {
                    try { contentResolver.takePersistableUriPermission(uri, persistFlags) } catch (e: Exception) { /* provider refused persistable grant; temporary grant still applies this session */ }
                }
                var name = uri.lastPathSegment ?: "كتاب"
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) name = cursor.getString(idx)
                    }
                }
                val book = Book(title = name, author = "", category = "", path = uri.toString(), format = name.substringAfterLast('.', "pdf"))
                books.add(book)
            }
            saveBooks()
            android.widget.Toast.makeText(this, "تم استيراد ${uris.size} كتاب", android.widget.Toast.LENGTH_SHORT).show()
            showMainWithFilter("", "الكل")
        }
        if (requestCode == 1002 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            importDb(uri)
        }
        if (requestCode == 1003 && resultCode == RESULT_OK) {
            // Re-link an existing book whose URI permission expired.
            // Only the file path is updated; title/author/category are preserved.
            val uri = data?.data
            val target = pendingRelink
            pendingRelink = null
            if (uri != null && target != null) {
                val persistFlags = (data?.flags ?: 0) and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                if (persistFlags != 0) {
                    try { contentResolver.takePersistableUriPermission(uri, persistFlags) } catch (e: Exception) { }
                }
                var pickedName: String? = null
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) pickedName = cursor.getString(idx)
                    }
                }
                val idx = books.indexOf(target)
                if (idx >= 0) {
                    val afterDot = pickedName?.substringAfterLast('.', "") ?: ""
                    val newFormat = if (afterDot.isNotEmpty()) afterDot else target.format
                    books[idx] = target.copy(path = uri.toString(), format = newFormat)
                    saveBooks()
                    android.widget.Toast.makeText(this, "تم ربط الملف بالكتاب بنجاح", android.widget.Toast.LENGTH_SHORT).show()
                    showMainWithFilter("", "الكل")
                }
            }
        }
    }
}
