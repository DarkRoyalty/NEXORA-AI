package ai.nexora.app

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.launch

private val EditorBackground = Color(0xFF171320)
private val EditorPanel = Color(0xFF241D30)
private val EditorText = Color(0xFFF7F2FF)
private val EditorMuted = Color(0xFFB4A9C1)
private val EditorAccent = Color(0xFFD1B5FF)


@Composable
private fun SlideFreeformCanvas(
    slideIndex: Int,
    elements: JSONArray,
    isRussian: Boolean,
    onElementChange: (Int, JSONObject) -> Unit
) {
    var selectedIndex by remember(slideIndex) { mutableStateOf(-1) }
    var resizing by remember(slideIndex) { mutableStateOf(false) }
    val currentElements by rememberUpdatedState(elements)
    val currentChange by rememberUpdatedState(onElementChange)
    val textMeasurer = rememberTextMeasurer()
    val background = Color(0xFFF4F0FF)
    Text(
        if (isRussian) "Холст слайда · перетаскивайте объекты пальцем" else "Slide canvas · drag objects with your finger",
        color = EditorAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold
    )
    Canvas(
        Modifier.fillMaxWidth().height(196.dp)
            .background(background, RoundedCornerShape(10.dp))
            .pointerInput(slideIndex) {
                var originX = 0f
                var originY = 0f
                var originWidth = 0f
                var originHeight = 0f
                var totalX = 0f
                var totalY = 0f
                var activeIndex = -1
                detectDragGestures(
                    onDragStart = { point ->
                        val scaleX = size.width / 13.333f
                        val scaleY = size.height / 7.5f
                        activeIndex = -1
                        resizing = false
                        for (i in currentElements.length() - 1 downTo 0) {
                            val item = currentElements.optJSONObject(i) ?: continue
                            val x = item.optDouble("x", 1.0).toFloat() * scaleX
                            val y = item.optDouble("y", 1.0).toFloat() * scaleY
                            val w = item.optDouble("width", 4.0).toFloat() * scaleX
                            val h = item.optDouble("height", 1.0).toFloat() * scaleY
                            if (point.x in x..(x + w) && point.y in y..(y + h)) {
                                activeIndex = i
                                selectedIndex = i
                                resizing = point.x >= x + w - 24f && point.y >= y + h - 24f
                                originX = item.optDouble("x", 1.0).toFloat()
                                originY = item.optDouble("y", 1.0).toFloat()
                                originWidth = item.optDouble("width", 4.0).toFloat()
                                originHeight = item.optDouble("height", 1.0).toFloat()
                                totalX = 0f
                                totalY = 0f
                                break
                            }
                        }
                        if (activeIndex == -1) selectedIndex = -1
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        if (activeIndex >= 0) {
                            totalX += amount.x
                            totalY += amount.y
                            val scaleX = size.width / 13.333f
                            val scaleY = size.height / 7.5f
                            val item = JSONObject((currentElements.optJSONObject(activeIndex) ?: JSONObject()).toString())
                            if (resizing) {
                                val width = (originWidth + totalX / scaleX).coerceIn(0.3f, 13.333f - originX)
                                val height = (originHeight + totalY / scaleY).coerceIn(0.3f, 7.5f - originY)
                                item.put("width", width.toDouble())
                                item.put("height", height.toDouble())
                            } else {
                                val x = (originX + totalX / scaleX).coerceIn(0f, 12.8f)
                                val y = (originY + totalY / scaleY).coerceIn(0f, 7.0f)
                                item.put("x", x.toDouble())
                                item.put("y", y.toDouble())
                            }
                            currentChange(activeIndex, item)
                        }
                    }
                )
            }
    ) {
        val scaleX = size.width / 13.333f
        val scaleY = size.height / 7.5f
        drawRect(background)
        for (i in 0 until elements.length()) {
            val item = elements.optJSONObject(i) ?: continue
            val left = item.optDouble("x", 1.0).toFloat() * scaleX
            val top = item.optDouble("y", 1.0).toFloat() * scaleY
            val width = item.optDouble("width", 4.0).toFloat() * scaleX
            val height = item.optDouble("height", 1.0).toFloat() * scaleY
            val fill = runCatching { Color(android.graphics.Color.parseColor("#" + item.optString("fill", "B88CFF"))) }.getOrElse { Color(0xFFB88CFF) }
            val textColor = runCatching { Color(android.graphics.Color.parseColor("#" + item.optString("textColor", "24202A"))) }.getOrElse { Color(0xFF24202A) }
            when (item.optString("type", "text")) {
                "ellipse" -> drawOval(fill, Offset(left, top), Size(width, height))
                "line" -> drawLine(fill, Offset(left, top), Offset(left + width, top + height), strokeWidth = 3f)
                "rectangle" -> drawRoundRect(fill, Offset(left, top), Size(width, height), androidx.compose.ui.geometry.CornerRadius(5f))
            }
            if (item.optString("type", "text") == "text" || item.optString("text").isNotBlank()) {
                val label = item.optString("text")
                if (label.isNotBlank()) {
                    drawText(
                        textMeasurer = textMeasurer,
                        text = label.take(90),
                        topLeft = Offset(left + 7f, top + 5f),
                        style = TextStyle(
                            color = textColor,
                            fontSize = item.optInt("fontSize", 20).coerceIn(8, 72).sp,
                            fontWeight = if (item.optBoolean("bold", false)) FontWeight.Bold else FontWeight.Normal
                        )
                    )
                }
            }
            if (i == selectedIndex) {
                drawRect(Color(0xFF7A42D6), Offset(left, top), Size(width, height), style = Stroke(width = 2.5f))
                drawCircle(Color(0xFF7A42D6), radius = 7f, center = Offset(left + width, top + height))
            }
        }
        drawRect(Color(0xFFD8CBE8), Offset.Zero, size, style = Stroke(width = 1f))
    }
    Text(
        if (selectedIndex >= 0) {
            if (isRussian) "Выбран слой ${selectedIndex + 1}: тяните за центр для перемещения или за маркер в углу для изменения размера." else "Layer ${selectedIndex + 1} selected: drag its body to move or the corner handle to resize."
        } else {
            if (isRussian) "Нажмите на объект, затем перетащите его." else "Tap an object, then drag it."
        },
        color = EditorMuted, fontSize = 9.sp
    )
}

private data class WorkbookPreviewSeries(val name: String, val values: List<Float>)

@Composable
private fun WorkbookChartPreview(chart: JSONObject, rows: JSONArray, isRussian: Boolean) {
    fun columnIndex(value: String): Int {
        var result = 0
        value.uppercase().forEach { result = result * 26 + (it - 'A' + 1) }
        return result - 1
    }
    val categoryColumn = columnIndex(chart.optString("categoryColumn", "A"))
    val valueColumns = chart.optJSONArray("valueColumns") ?: JSONArray().put("B")
    val headerRow = chart.optInt("headerRow", 1)
    val firstRow = chart.optInt("firstDataRow", 2)
    val lastRow = chart.optInt("lastDataRow", maxOf(firstRow, rows.length()))
    val categories = mutableListOf<String>()
    val series = (0 until valueColumns.length()).mapNotNull { seriesIndex ->
        val columnName = valueColumns.optString(seriesIndex)
        val column = columnIndex(columnName)
        val values = mutableListOf<Float>()
        var valid = true
        for (rowNumber in firstRow..lastRow) {
            val row = rows.optJSONArray(rowNumber - 1)
            val number = row?.optString(column)?.trim()?.toFloatOrNull()
            if (number == null || !number.isFinite()) valid = false
            values.add(number ?: 0f)
        }
        val name = rows.optJSONArray(headerRow - 1)?.optString(column)?.takeIf { it.isNotBlank() } ?: columnName
        if (valid && values.isNotEmpty()) WorkbookPreviewSeries(name, values) else null
    }
    for (rowNumber in firstRow..lastRow) {
        val category = rows.optJSONArray(rowNumber - 1)?.optString(categoryColumn).orEmpty()
        categories.add(category.ifBlank { rowNumber.toString() })
    }
    val type = chart.optString("type", "bar")
    val palette = listOf(Color(0xFFB88CFF), Color(0xFFFF78C8), Color(0xFF70D6C2), Color(0xFFFFC56D), Color(0xFF82A9FF), Color(0xFFE99CFF))
    Text(if (isRussian) "Предпросмотр диаграммы" else "Chart preview", color = EditorAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    Text(chart.optString("title", "Chart"), color = EditorText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    if (series.isEmpty() || categories.isEmpty()) {
        Text(if (isRussian) "Нет числовых данных для выбранного диапазона. Проверьте столбцы и строки." else "No numeric data in this range. Check the selected columns and rows.", color = Color(0xFFFFB4AB), fontSize = 9.sp)
        return
    }
    Canvas(Modifier.fillMaxWidth().height(156.dp)) {
        val left = 14f
        val top = 10f
        val chartWidth = (size.width - 28f).coerceAtLeast(1f)
        val chartHeight = (size.height - 24f).coerceAtLeast(1f)
        val baseline = top + chartHeight
        drawLine(EditorMuted.copy(alpha = 0.55f), Offset(left, top), Offset(left, baseline), 1.2f)
        drawLine(EditorMuted.copy(alpha = 0.55f), Offset(left, baseline), Offset(left + chartWidth, baseline), 1.2f)
        if (type == "pie") {
            val values = series.first().values.map { it.coerceAtLeast(0f) }
            val total = values.sum()
            if (total > 0f) {
                val diameter = minOf(chartWidth, chartHeight)
                var angle = -90f
                values.forEachIndexed { index, value ->
                    val sweep = value / total * 360f
                    drawArc(palette[index % palette.size], angle, sweep, true,
                        topLeft = Offset(left + (chartWidth - diameter) / 2f, top + (chartHeight - diameter) / 2f),
                        size = Size(diameter, diameter))
                    angle += sweep
                }
            }
        } else {
            val maxValue = (series.flatMap { it.values }.maxOrNull() ?: 1f).coerceAtLeast(1f)
            if (type == "line") {
                series.forEachIndexed { seriesIndex, item ->
                    val points = item.values.mapIndexed { index, value ->
                        Offset(left + chartWidth * (index.toFloat() / maxOf(1, categories.size - 1)), baseline - chartHeight * (value.coerceAtLeast(0f) / maxValue))
                    }
                    points.zipWithNext().forEach { (a, b) -> drawLine(palette[seriesIndex % palette.size], a, b, 3f) }
                    points.forEach { drawCircle(palette[seriesIndex % palette.size], 4f, it) }
                }
            } else {
                val groupWidth = chartWidth / categories.size.coerceAtLeast(1)
                val totalBars = series.size.coerceAtLeast(1)
                val barWidth = (groupWidth * 0.72f / totalBars).coerceAtLeast(2f)
                series.forEachIndexed { seriesIndex, item ->
                    item.values.forEachIndexed { index, value ->
                        val barHeight = chartHeight * (value.coerceAtLeast(0f) / maxValue)
                        val x = left + groupWidth * index + groupWidth * 0.14f + barWidth * seriesIndex
                        drawRect(palette[seriesIndex % palette.size], Offset(x, baseline - barHeight), Size(barWidth * 0.88f, barHeight))
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        series.forEachIndexed { index, entry ->
            Text("● " + entry.name, color = palette[index % palette.size], fontSize = 9.sp, maxLines = 1)
        }
    }
    Text(categories.joinToString("   ·   "), color = EditorMuted, fontSize = 8.sp, maxLines = 2)
    if (type == "pie" && series.size > 1) {
        Text(if (isRussian) "Круговая диаграмма использует только первый ряд значений." else "Pie preview uses only the first value series.", color = EditorMuted, fontSize = 8.sp)
    }
}


@Composable
fun OfficeEditorDialog(
    contentJson: String,
    isRussian: Boolean,
    saving: Boolean,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember(contentJson) {
        mutableStateOf(runCatching { JSONObject(contentJson).toString() }.getOrElse { JSONObject().put("title", "Document").put("summary", "").put("sections", JSONArray()).put("slides", JSONArray()).put("tables", JSONArray()).put("sheets", JSONArray()).toString() })
    }
    var tab by remember(contentJson) { mutableStateOf("document") }
    var selectedCitationTarget by remember(contentJson) { mutableStateOf(0 to 0) }
    val content = remember(draft) { runCatching { JSONObject(draft) }.getOrElse { JSONObject() } }
    val sections = content.optJSONArray("sections") ?: JSONArray()
    val slides = content.optJSONArray("slides") ?: JSONArray()
    val tables = content.optJSONArray("tables") ?: JSONArray()
    val sheets = content.optJSONArray("sheets") ?: JSONArray()
    val tabs = listOf("document", "slides", "tables", "sheets", "sources", "style")
    fun mutate(block: (JSONObject) -> Unit) {
        val updated = JSONObject(draft)
        block(updated)
        draft = updated.toString()
    }
    fun insertResearchSources(selected: List<ResearchSourceDto>) {
        if (selected.isEmpty()) return
        mutate { root ->
            val allSources = root.optJSONArray("sources") ?: JSONArray()
            val byDoi = linkedMapOf<String, JSONObject>()
            for (index in 0 until allSources.length()) {
                val item = allSources.optJSONObject(index) ?: continue
                val doi = item.optString("doi").lowercase()
                if (doi.isNotBlank()) byDoi[doi] = JSONObject(item.toString())
            }
            selected.forEach { source ->
                if (source.doi.isNotBlank()) {
                    byDoi[source.doi.lowercase()] = JSONObject()
                        .put("title", source.title)
                        .put("authors", JSONArray(source.authors))
                        .put("year", source.year)
                        .put("containerTitle", source.containerTitle)
                        .put("publisher", source.publisher)
                        .put("type", source.type)
                        .put("doi", source.doi)
                        .put("url", source.url)
                        .put("metadataVerified", source.metadataVerified)
                        .put("verificationProvider", source.verificationProvider)
                }
            }
            val sources = byDoi.values.toList()
            root.put("sources", JSONArray(sources))
            val citations = sources.mapIndexed { index, source ->
                val authorArray = source.optJSONArray("authors") ?: JSONArray()
                val authors = (0 until authorArray.length()).joinToString(", ") { authorArray.optString(it) }.ifBlank { "Author not listed" }
                val year = source.optString("year").ifBlank { "n.d." }
                val venue = source.optString("containerTitle").ifBlank { source.optString("publisher").ifBlank { "Publication metadata" } }
                "[${index + 1}] $authors ($year). ${source.optString("title")}. $venue. ${source.optString("url")}"
            }

            val sectionArray = root.optJSONArray("sections") ?: JSONArray()
            val rebuiltSections = JSONArray()
            var referencesAdded = false
            for (index in 0 until sectionArray.length()) {
                val section = sectionArray.optJSONObject(index) ?: continue
                if (section.optString("heading").equals("Verified references", true) ||
                    section.optString("heading").equals("Проверенные источники", true)
                ) {
                    if (!referencesAdded) {
                        rebuiltSections.put(JSONObject().put("heading", "Verified references").put("body", JSONArray(citations)))
                        referencesAdded = true
                    }
                } else rebuiltSections.put(section)
            }
            if (!referencesAdded) rebuiltSections.put(JSONObject().put("heading", "Verified references").put("body", JSONArray(citations)))
            root.put("sections", rebuiltSections)

            val slideArray = root.optJSONArray("slides") ?: JSONArray()
            val rebuiltSlides = JSONArray()
            for (index in 0 until slideArray.length()) {
                val slide = slideArray.optJSONObject(index) ?: continue
                if (!slide.optString("title").startsWith("References", true)) rebuiltSlides.put(slide)
            }
            for (start in citations.indices step 5) {
                rebuiltSlides.put(JSONObject()
                    .put("title", if (start == 0) "References" else "References (continued)")
                    .put("bullets", JSONArray(citations.subList(start, minOf(start + 5, citations.size))))
                    .put("notes", "Bibliographic metadata retrieved from Crossref. Metadata verification does not imply peer-review verification."))
            }
            root.put("slides", rebuiltSlides)

            val sheetArray = root.optJSONArray("sheets") ?: JSONArray()
            val rebuiltSheets = JSONArray()
            for (index in 0 until sheetArray.length()) {
                val sheet = sheetArray.optJSONObject(index) ?: continue
                if (!sheet.optString("name").equals("Sources", true)) rebuiltSheets.put(sheet)
            }
            val rows = JSONArray().put(JSONArray(listOf("Title", "Authors", "Year", "Journal / Publisher", "DOI", "Metadata source")))
            sources.forEach { source ->
                val authors = source.optJSONArray("authors") ?: JSONArray()
                rows.put(JSONArray().put(source.optString("title"))
                    .put((0 until authors.length()).joinToString(", ") { authors.optString(it) })
                    .put(source.optString("year"))
                    .put(source.optString("containerTitle").ifBlank { source.optString("publisher") })
                    .put(source.optString("doi"))
                    .put(source.optString("verificationProvider", "Crossref")))
            }
            rebuiltSheets.put(JSONObject().put("name", "Sources").put("rows", rows))
            root.put("sheets", rebuiltSheets)
        }
    }
    fun replaceArray(key: String, array: JSONArray) = mutate { it.put(key, array) }
    fun updateObjectArray(key: String, index: Int, block: (JSONObject) -> Unit) {
        val array = (JSONObject(draft).optJSONArray(key) ?: JSONArray())
        val old = array.optJSONObject(index) ?: JSONObject()
        val updatedObject = JSONObject(old.toString())
        block(updatedObject)
        val rebuilt = JSONArray()
        for (i in 0 until array.length()) rebuilt.put(if (i == index) updatedObject else array.opt(i))
        mutate { it.put(key, rebuilt) }
    }
    fun removeObject(key: String, index: Int) {
        val array = JSONObject(draft).optJSONArray(key) ?: JSONArray()
        val rebuilt = JSONArray()
        for (i in 0 until array.length()) if (i != index) rebuilt.put(array.opt(i))
        replaceArray(key, rebuilt)
    }
    fun addObject(key: String, value: JSONObject) {
        val array = JSONObject(draft).optJSONArray(key) ?: JSONArray()
        array.put(value)
        replaceArray(key, array)
    }
    fun updateParagraphRun(sectionIndex: Int, paragraphIndex: Int, runIndex: Int, styleKey: String, value: Any?) {
        mutate { root ->
            val sectionArray = root.optJSONArray("sections") ?: JSONArray()
            val section = sectionArray.optJSONObject(sectionIndex) ?: JSONObject()
            val paragraphs = section.optJSONArray("body") ?: JSONArray()
            val paragraphText = paragraphs.optString(paragraphIndex)
            val runsByParagraph = section.optJSONArray("bodyRuns") ?: JSONArray()
            while (runsByParagraph.length() <= paragraphIndex) {
                val initial = JSONArray().put(JSONObject().put("text", if (runsByParagraph.length() == paragraphIndex) paragraphText else ""))
                runsByParagraph.put(initial)
            }
            val runs = runsByParagraph.optJSONArray(paragraphIndex) ?: JSONArray()
            while (runs.length() <= runIndex) runs.put(JSONObject().put("text", ""))
            val run = runs.optJSONObject(runIndex) ?: JSONObject()
            if (value == null) run.remove(styleKey) else run.put(styleKey, value)
            runs.put(runIndex, run)
            runsByParagraph.put(paragraphIndex, runs)
            section.put("bodyRuns", runsByParagraph)
            sectionArray.put(sectionIndex, section)
            root.put("sections", sectionArray)
        }
    }
    fun addParagraphRun(sectionIndex: Int, paragraphIndex: Int) {
        mutate { root ->
            val sectionArray = root.optJSONArray("sections") ?: JSONArray()
            val section = sectionArray.optJSONObject(sectionIndex) ?: JSONObject()
            val paragraphs = section.optJSONArray("body") ?: JSONArray()
            val runsByParagraph = section.optJSONArray("bodyRuns") ?: JSONArray()
            while (runsByParagraph.length() <= paragraphIndex) {
                runsByParagraph.put(JSONArray().put(JSONObject().put("text", paragraphs.optString(runsByParagraph.length()))))
            }
            val runs = runsByParagraph.optJSONArray(paragraphIndex) ?: JSONArray()
            runs.put(JSONObject().put("text", ""))
            runsByParagraph.put(paragraphIndex, runs)
            section.put("bodyRuns", runsByParagraph)
            sectionArray.put(sectionIndex, section)
            root.put("sections", sectionArray)
        }
    }
    fun removeParagraphRun(sectionIndex: Int, paragraphIndex: Int, runIndex: Int) {
        mutate { root ->
            val sectionArray = root.optJSONArray("sections") ?: JSONArray()
            val section = sectionArray.optJSONObject(sectionIndex) ?: JSONObject()
            val runsByParagraph = section.optJSONArray("bodyRuns") ?: JSONArray()
            val runs = runsByParagraph.optJSONArray(paragraphIndex) ?: JSONArray()
            val rebuilt = JSONArray()
            for (i in 0 until runs.length()) if (i != runIndex) rebuilt.put(runs.opt(i))
            if (rebuilt.length() == 0) rebuilt.put(JSONObject().put("text", ""))
            runsByParagraph.put(paragraphIndex, rebuilt)
            section.put("bodyRuns", runsByParagraph)
            sectionArray.put(sectionIndex, section)
            root.put("sections", sectionArray)
        }
    }
    fun updateParagraphStyle(sectionIndex: Int, paragraphIndex: Int, styleKey: String, value: Any) {
        mutate { root ->
            val sectionArray = root.optJSONArray("sections") ?: JSONArray()
            val section = sectionArray.optJSONObject(sectionIndex) ?: JSONObject()
            val styles = section.optJSONArray("bodyStyles") ?: JSONArray()
            while (styles.length() <= paragraphIndex) styles.put(JSONObject())
            val style = styles.optJSONObject(paragraphIndex) ?: JSONObject()
            style.put(styleKey, value)
            styles.put(paragraphIndex, style)
            section.put("bodyStyles", styles)
            sectionArray.put(sectionIndex, section)
            root.put("sections", sectionArray)
        }
    }
    fun updateSlideDesign(slideIndex: Int, styleKey: String, value: Any) {
        updateObjectArray("slides", slideIndex) { slide ->
            val design = slide.optJSONObject("design") ?: JSONObject()
            design.put(styleKey, value)
            slide.put("design", design)
        }
    }
    fun updatePageLayout(styleKey: String, value: Any) {
        mutate { root ->
            val page = root.optJSONObject("pageLayout") ?: JSONObject()
            page.put(styleKey, value)
            root.put("pageLayout", page)
        }
    }
    fun updateSlideChart(slideIndex: Int, chartIndex: Int, block: (JSONObject) -> Unit) {
        updateObjectArray("slides", slideIndex) { slide ->
            val charts = slide.optJSONArray("charts") ?: JSONArray()
            val chart = JSONObject((charts.optJSONObject(chartIndex) ?: JSONObject()).toString())
            block(chart)
            charts.put(chartIndex, chart)
            slide.put("charts", charts)
        }
    }
    fun updateSlideElement(slideIndex: Int, elementIndex: Int, block: (JSONObject) -> Unit) {
        updateObjectArray("slides", slideIndex) { slide ->
            val elements = slide.optJSONArray("elements") ?: JSONArray()
            val element = JSONObject((elements.optJSONObject(elementIndex) ?: JSONObject()).toString())
            block(element)
            elements.put(elementIndex, element)
            slide.put("elements", elements)
        }
    }
    fun addSlideElement(slideIndex: Int, type: String) {
        updateObjectArray("slides", slideIndex) { slide ->
            val elements = slide.optJSONArray("elements") ?: JSONArray()
            if (elements.length() < 40) elements.put(JSONObject()
                .put("type", type)
                .put("text", if (type == "text") (if (isRussian) "Новый текстовый блок" else "New text block") else "")
                .put("x", 1.0).put("y", 1.0).put("width", 4.0).put("height", 1.0)
                .put("fill", "B88CFF").put("textColor", "24202A")
                .put("fontSize", 20).put("bold", false).put("alignment", "left"))
            slide.put("elements", elements)
        }
    }
    fun removeSlideElement(slideIndex: Int, elementIndex: Int) {
        updateObjectArray("slides", slideIndex) { slide ->
            val elements = slide.optJSONArray("elements") ?: JSONArray()
            val rebuilt = JSONArray()
            for (i in 0 until elements.length()) if (i != elementIndex) rebuilt.put(elements.opt(i))
            slide.put("elements", rebuilt)
        }
    }
    fun moveSlideElement(slideIndex: Int, elementIndex: Int, delta: Int) {
        updateObjectArray("slides", slideIndex) { slide ->
            val elements = slide.optJSONArray("elements") ?: JSONArray()
            val target = elementIndex + delta
            if (target in 0 until elements.length()) {
                val values = (0 until elements.length()).map { elements.opt(it) }.toMutableList()
                val selected = values.removeAt(elementIndex)
                values.add(target, selected)
                val reordered = JSONArray()
                values.forEach { reordered.put(it) }
                slide.put("elements", reordered)
            }
        }
    }

    fun addSlideChart(slideIndex: Int) {
        updateObjectArray("slides", slideIndex) { slide ->
            val charts = slide.optJSONArray("charts") ?: JSONArray()
            val chart = JSONObject()
                .put("type", "bar")
                .put("title", if (isRussian) "Новая диаграмма" else "New chart")
                .put("categories", JSONArray().put("A").put("B").put("C"))
                .put("series", JSONArray().put(JSONObject().put("name", "Series 1").put("values", JSONArray().put(1).put(2).put(3))))
            charts.put(chart)
            slide.put("charts", charts)
        }
    }
    fun removeSlideChart(slideIndex: Int, chartIndex: Int) {
        updateObjectArray("slides", slideIndex) { slide ->
            val charts = slide.optJSONArray("charts") ?: JSONArray()
            val rebuilt = JSONArray()
            for (i in 0 until charts.length()) if (i != chartIndex) rebuilt.put(charts.opt(i))
            slide.put("charts", rebuilt)
        }
    }
    fun updateChartSeries(slideIndex: Int, chartIndex: Int, seriesIndex: Int, block: (JSONObject) -> Unit) {
        updateSlideChart(slideIndex, chartIndex) { chart ->
            val series = chart.optJSONArray("series") ?: JSONArray()
            val item = JSONObject((series.optJSONObject(seriesIndex) ?: JSONObject()).toString())
            block(item)
            series.put(seriesIndex, item)
            chart.put("series", series)
        }
    }
    fun addChartSeries(slideIndex: Int, chartIndex: Int) {
        updateSlideChart(slideIndex, chartIndex) { chart ->
            val series = chart.optJSONArray("series") ?: JSONArray()
            if (series.length() < 6) {
                val categories = chart.optJSONArray("categories") ?: JSONArray()
                val values = JSONArray()
                repeat(categories.length()) { values.put(0) }
                series.put(JSONObject().put("name", "Series ${series.length() + 1}").put("values", values))
                chart.put("series", series)
            }
        }
    }
    fun updateSheetChart(sheetIndex: Int, chartIndex: Int, block: (JSONObject) -> Unit) {
        updateObjectArray("sheets", sheetIndex) { sheet ->
            val charts = sheet.optJSONArray("charts") ?: JSONArray()
            val chart = JSONObject((charts.optJSONObject(chartIndex) ?: JSONObject()).toString())
            block(chart)
            charts.put(chartIndex, chart)
            sheet.put("charts", charts)
        }
    }
    fun addSheetChart(sheetIndex: Int) {
        updateObjectArray("sheets", sheetIndex) { sheet ->
            val charts = sheet.optJSONArray("charts") ?: JSONArray()
            charts.put(JSONObject()
                .put("type", "bar")
                .put("title", if (isRussian) "Новая диаграмма" else "New chart")
                .put("categoryColumn", "A")
                .put("valueColumns", JSONArray().put("B"))
                .put("headerRow", 1)
                .put("firstDataRow", 2)
                .put("lastDataRow", maxOf(2, (sheet.optJSONArray("rows") ?: JSONArray()).length())))
            sheet.put("charts", charts)
        }
    }
    fun removeSheetChart(sheetIndex: Int, chartIndex: Int) {
        updateObjectArray("sheets", sheetIndex) { sheet ->
            val charts = sheet.optJSONArray("charts") ?: JSONArray()
            val rebuilt = JSONArray()
            for (i in 0 until charts.length()) if (i != chartIndex) rebuilt.put(charts.opt(i))
            sheet.put("charts", rebuilt)
        }
    }
    fun updateCellStyle(sheetIndex: Int, cellRef: String, styleKey: String, value: Any) {
        updateObjectArray("sheets", sheetIndex) { sheet ->
            val styles = sheet.optJSONArray("cellStyles") ?: JSONArray()
            var found = -1
            for (i in 0 until styles.length()) {
                if (styles.optJSONObject(i)?.optString("cell")?.equals(cellRef.trim().uppercase()) == true) {
                    found = i
                    break
                }
            }
            val cellStyle = if (found >= 0) styles.optJSONObject(found) ?: JSONObject() else JSONObject().put("cell", cellRef.trim().uppercase())
            cellStyle.put(styleKey, value)
            if (found >= 0) styles.put(found, cellStyle) else styles.put(cellStyle)
            sheet.put("cellStyles", styles)
        }
    }
    fun moveObject(key: String, index: Int, delta: Int) {
        val array = JSONObject(draft).optJSONArray(key) ?: JSONArray()
        val target = index + delta
        if (target !in 0 until array.length()) return
        val values = (0 until array.length()).map { array.opt(it) }.toMutableList()
        val item = values.removeAt(index)
        values.add(target, item)
        val rebuilt = JSONArray()
        values.forEach { rebuilt.put(it) }
        replaceArray(key, rebuilt)
    }

    fun updateSheetCell(sheetIndex: Int, rowIndex: Int, columnIndex: Int, value: String) {
        updateObjectArray("sheets", sheetIndex) { sheet ->
            val oldRows = sheet.optJSONArray("rows") ?: JSONArray()
            val updatedRows = JSONArray()
            for (r in 0 until maxOf(oldRows.length(), rowIndex + 1)) {
                val oldRow = oldRows.optJSONArray(r) ?: JSONArray()
                val updatedRow = JSONArray()
                for (c in 0 until maxOf(oldRow.length(), columnIndex + 1)) {
                    val oldValue = oldRow.opt(c)
                    updatedRow.put(if (r == rowIndex && c == columnIndex) value else if (oldValue == null || oldValue == JSONObject.NULL) "" else oldValue)
                }
                updatedRows.put(updatedRow)
            }
            sheet.put("rows", updatedRows)
        }
    }

    fun text(key: String, value: String) = mutate { it.put(key, value) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().height(740.dp),
            color = EditorBackground,
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (isRussian) "NEXORA · Office Editor" else "NEXORA · Office Editor", color = EditorAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(if (isRussian) "Структурное редактирование" else "Structured editing", color = EditorText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(if (isRussian) "Закрыть" else "Close", color = EditorAccent, modifier = Modifier.clickableEditor { onDismiss() }.padding(7.dp), fontSize = 11.sp)
                }
                Text(if (isRussian) "Редактируется копия содержимого. Сохранение создаст новую версию, исходный файл останется неизменным." else "You are editing a working copy. Saving creates a new version and leaves the original artifact unchanged.", color = EditorMuted, fontSize = 10.sp, lineHeight = 14.sp)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tabs.forEach { key ->
                        val label = when (key) {
                            "document" -> if (isRussian) "Документ" else "Document"
                            "slides" -> if (isRussian) "Слайды" else "Slides"
                            "tables" -> if (isRussian) "Таблицы" else "Tables"
                            "sheets" -> if (isRussian) "Excel" else "Workbook"
                            "sources" -> if (isRussian) "Источники" else "Sources"
                            else -> if (isRussian) "Стиль" else "Style"
                        }
                        Button(onClick = { tab = key }, colors = ButtonDefaults.buttonColors(containerColor = if (tab == key) EditorAccent else EditorPanel, contentColor = if (tab == key) Color(0xFF21152F) else EditorText), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 7.dp)) {
                            Text(label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (tab) {
                        "document" -> {
                            EditorField(if (isRussian) "Название" else "Title", content.optString("title"), { text("title", it) })
                            EditorField(if (isRussian) "Краткое описание" else "Summary", content.optString("summary"), { text("summary", it) }, height = 90)
                            val page = content.optJSONObject("pageLayout") ?: JSONObject()
                            EditorCard {
                                Text(if (isRussian) "Параметры страницы DOCX" else "DOCX page setup", color = EditorAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    val pageSize = page.optString("size", "A4")
                                    EditorAction("Формат: $pageSize") { updatePageLayout("size", if (pageSize == "A4") "LETTER" else "A4") }
                                    val orientation = page.optString("orientation", "portrait")
                                    EditorAction(if (orientation == "portrait") (if (isRussian) "Книжная" else "Portrait") else (if (isRussian) "Альбомная" else "Landscape")) {
                                        updatePageLayout("orientation", if (orientation == "portrait") "landscape" else "portrait")
                                    }
                                }
                                val margin = page.optString("margin", "normal")
                                EditorAction((if (isRussian) "Поля: " else "Margins: ") + when (margin) { "narrow" -> if (isRussian) "Узкие" else "Narrow"; "wide" -> if (isRussian) "Широкие" else "Wide"; else -> if (isRussian) "Обычные" else "Normal" }) {
                                    updatePageLayout("margin", when (margin) { "normal" -> "narrow"; "narrow" -> "wide"; else -> "normal" })
                                }
                                EditorField(if (isRussian) "Текст верхнего колонтитула" else "Header text", page.optString("header"), { updatePageLayout("header", it) }, height = 52)
                                EditorField(if (isRussian) "Текст нижнего колонтитула" else "Footer text", page.optString("footer"), { updatePageLayout("footer", it) }, height = 52)
                                EditorAction(if (page.optBoolean("pageNumbers", false)) (if (isRussian) "✓ Нумерация страниц" else "✓ Page numbers") else (if (isRussian) "Добавить номера страниц" else "Add page numbers")) {
                                    updatePageLayout("pageNumbers", !page.optBoolean("pageNumbers", false))
                                }
                            }
                            (0 until sections.length()).forEach { index ->
                                val section = sections.optJSONObject(index) ?: JSONObject()
                                EditorCard {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (isRussian) "Раздел ${index + 1}" else "Section ${index + 1}", color = EditorAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        EditorAction("↑") { moveObject("sections", index, -1) }
                                        EditorAction("↓") { moveObject("sections", index, 1) }
                                        EditorAction(if (isRussian) "Удалить" else "Remove") { removeObject("sections", index) }
                                    }
                                    EditorField(if (isRussian) "Заголовок раздела" else "Section heading", section.optString("heading"), { value -> updateObjectArray("sections", index) { it.put("heading", value) } })
                                    val body = section.optJSONArray("body") ?: JSONArray()
                                    EditorField(if (isRussian) "Абзацы (пустая строка — новый абзац)" else "Paragraphs (blank line starts a new paragraph)", (0 until body.length()).joinToString("\n\n") { body.optString(it) }, { value ->
                                        val paragraphs = JSONArray()
                                        value.split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }.forEach { paragraphs.put(it.trim()) }
                                        updateObjectArray("sections", index) {
                                            it.put("body", paragraphs)
                                            it.put("bodyRuns", JSONArray())
                                        }
                                    }, height = 170)
                                    val bodyStyles = section.optJSONArray("bodyStyles") ?: JSONArray()
                                    if (body.length() > 0) {
                                        Text(if (isRussian) "Форматирование абзацев" else "Paragraph formatting", color = EditorMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                        (0 until body.length()).forEach { paragraphIndex ->
                                            val paragraphStyle = bodyStyles.optJSONObject(paragraphIndex) ?: JSONObject()
                                            val paragraphBold = paragraphStyle.optBoolean("bold", false)
                                            val paragraphItalic = paragraphStyle.optBoolean("italic", false)
                                            val paragraphSize = paragraphStyle.optInt("fontSize", 11).coerceIn(9, 24)
                                            val paragraphAlignment = paragraphStyle.optString("alignment", "left")
                                            val alignments = listOf("left", "center", "right", "justify")
                                            val alignmentLabels = if (isRussian) listOf("Слева", "По центру", "Справа", "По ширине") else listOf("Left", "Center", "Right", "Justify")
                                            val alignmentIndex = alignments.indexOf(paragraphAlignment).coerceAtLeast(0)
                                            val paragraphUnderline = paragraphStyle.optBoolean("underline", false)
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                Text(
                                                    (paragraphIndex + 1).toString() + ". " + body.optString(paragraphIndex),
                                                    color = EditorText,
                                                    fontSize = 9.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f).background(if (selectedCitationTarget == (index to paragraphIndex)) EditorPanel else Color.Transparent, RoundedCornerShape(6.dp)).clickableEditor { selectedCitationTarget = index to paragraphIndex }
                                                )
                                                EditorAction(if (paragraphBold) "B" else "b") { updateParagraphStyle(index, paragraphIndex, "bold", !paragraphBold) }
                                                EditorAction(if (paragraphItalic) "I" else "i") { updateParagraphStyle(index, paragraphIndex, "italic", !paragraphItalic) }
                                                EditorAction(if (paragraphUnderline) "U̲" else "U") { updateParagraphStyle(index, paragraphIndex, "underline", !paragraphUnderline) }
                                                EditorAction("−") { updateParagraphStyle(index, paragraphIndex, "fontSize", (paragraphSize - 1).coerceAtLeast(9)) }
                                                Text("$paragraphSize", color = EditorMuted, fontSize = 9.sp)
                                                EditorAction("+") { updateParagraphStyle(index, paragraphIndex, "fontSize", (paragraphSize + 1).coerceAtMost(24)) }
                                            }
                                            val bodyRuns = section.optJSONArray("bodyRuns") ?: JSONArray()
                                            val paragraphRuns = bodyRuns.optJSONArray(paragraphIndex)
                                                ?: JSONArray().put(JSONObject().put("text", body.optString(paragraphIndex)))
                                            Text(if (isRussian) "Предпросмотр форматирования" else "Formatting preview", color = EditorMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                buildAnnotatedString {
                                                    (0 until paragraphRuns.length()).forEach { previewIndex ->
                                                        val previewRun = paragraphRuns.optJSONObject(previewIndex) ?: JSONObject()
                                                        val previewColor = runCatching {
                                                            Color(android.graphics.Color.parseColor("#" + previewRun.optString("textColor", paragraphStyle.optString("textColor", "24202A"))))
                                                        }.getOrElse { EditorText }
                                                        withStyle(
                                                            SpanStyle(
                                                                color = previewColor,
                                                                fontSize = previewRun.optInt("fontSize", paragraphSize).coerceIn(8, 48).sp,
                                                                fontWeight = if (previewRun.optBoolean("bold", paragraphBold)) FontWeight.Bold else FontWeight.Normal,
                                                                fontStyle = if (previewRun.optBoolean("italic", paragraphItalic)) FontStyle.Italic else FontStyle.Normal,
                                                                textDecoration = if (previewRun.optBoolean("underline", false)) TextDecoration.Underline else TextDecoration.None
                                                            )
                                                        ) {
                                                            append(previewRun.optString("text"))
                                                        }
                                                    }
                                                },
                                                color = EditorText,
                                                fontSize = 11.sp,
                                                modifier = Modifier.fillMaxWidth().background(Color(0xFF171320), RoundedCornerShape(8.dp)).padding(9.dp)
                                            )
                                            (0 until paragraphRuns.length()).forEach { runIndex ->
                                                val run = paragraphRuns.optJSONObject(runIndex) ?: JSONObject()
                                                val runText = run.optString("text")
                                                val runBold = run.optBoolean("bold", paragraphBold)
                                                val runItalic = run.optBoolean("italic", paragraphItalic)
                                                val runUnderline = run.optBoolean("underline", false)
                                                val runSize = run.optInt("fontSize", paragraphSize).coerceIn(8, 48)
                                                val runColor = run.optString("textColor", paragraphStyle.optString("textColor", "24202A"))
                                                EditorField(
                                                    (if (isRussian) "Фрагмент " else "Fragment ") + (runIndex + 1),
                                                    runText,
                                                    { value -> updateParagraphRun(index, paragraphIndex, runIndex, "text", value.take(20000)) },
                                                    height = 54
                                                )
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    EditorAction(if (runBold) "B" else "b") { updateParagraphRun(index, paragraphIndex, runIndex, "bold", !runBold) }
                                                    EditorAction(if (runItalic) "I" else "i") { updateParagraphRun(index, paragraphIndex, runIndex, "italic", !runItalic) }
                                                    EditorAction(if (runUnderline) "U̲" else "U") { updateParagraphRun(index, paragraphIndex, runIndex, "underline", !runUnderline) }
                                                    EditorAction("−") { updateParagraphRun(index, paragraphIndex, runIndex, "fontSize", (runSize - 1).coerceAtLeast(8)) }
                                                    Text("$runSize", color = EditorMuted, fontSize = 9.sp)
                                                    EditorAction("+") { updateParagraphRun(index, paragraphIndex, runIndex, "fontSize", (runSize + 1).coerceAtMost(48)) }
                                                    if (paragraphRuns.length() > 1) {
                                                        EditorAction(if (isRussian) "Удалить фрагмент" else "Remove fragment") { removeParagraphRun(index, paragraphIndex, runIndex) }
                                                    }
                                                }
                                                EditorField(
                                                    if (isRussian) "Цвет фрагмента HEX" else "Fragment color HEX",
                                                    runColor,
                                                    { value ->
                                                        val normalized = value.trim().removePrefix("#").uppercase().take(6)
                                                        if (normalized.matches(Regex("[0-9A-F]{6}"))) updateParagraphRun(index, paragraphIndex, runIndex, "textColor", normalized)
                                                    },
                                                    height = 48
                                                )
                                            }
                                            EditorAction(if (isRussian) "+ Добавить фрагмент" else "+ Add fragment") { addParagraphRun(index, paragraphIndex) }
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                EditorAction(alignmentLabels[alignmentIndex]) {
                                                    updateParagraphStyle(index, paragraphIndex, "alignment", alignments[(alignmentIndex + 1) % alignments.size])
                                                }
                                                Box(Modifier.weight(1f)) {
                                                    EditorField(if (isRussian) "Цвет текста HEX" else "Text color HEX", paragraphStyle.optString("textColor", "24202A"), { value ->
                                                        updateParagraphStyle(index, paragraphIndex, "textColor", value.trim().removePrefix("#").uppercase().take(6))
                                                    }, height = 48)
                                                }
                                            }
                                        }
                                    }
                                    OfficeImageEditor(
                                        image = section.optJSONObject("image"),
                                        isRussian = isRussian,
                                        maximumWidth = 6.0f,
                                        defaultAlignment = "center",
                                        onImageSelected = { data -> updateObjectArray("sections", index) { it.put("image", JSONObject().put("data", data).put("alt", section.optString("heading")).put("width", 4.5).put("alignment", "center").put("crop", false)) } },
                                        onImageUpdate = { key, value -> updateObjectArray("sections", index) { item -> val image = item.optJSONObject("image") ?: JSONObject(); image.put(key, value); item.put("image", image) } },
                                        onRemove = { updateObjectArray("sections", index) { it.put("image", JSONObject()) } }
                                    )
                                }
                            }
                            EditorAction(if (isRussian) "+ Добавить раздел" else "+ Add section") { addObject("sections", JSONObject().put("heading", if (isRussian) "Новый раздел" else "New section").put("body", JSONArray())) }
                        }
                        "slides" -> {
                            (0 until slides.length()).forEach { index ->
                                val slide = slides.optJSONObject(index) ?: JSONObject()
                                EditorCard {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (isRussian) "Слайд ${index + 1}" else "Slide ${index + 1}", color = EditorAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        EditorAction("↑") { moveObject("slides", index, -1) }
                                        EditorAction("↓") { moveObject("slides", index, 1) }
                                        EditorAction(if (isRussian) "Удалить" else "Remove") { removeObject("slides", index) }
                                    }
                                    EditorField(if (isRussian) "Заголовок" else "Title", slide.optString("title"), { value -> updateObjectArray("slides", index) { it.put("title", value) } })
                                    val bullets = slide.optJSONArray("bullets") ?: JSONArray()
                                    EditorField(if (isRussian) "Тезисы — по одному на строку" else "Bullet points — one per line", (0 until bullets.length()).joinToString("\n") { bullets.optString(it) }, { value ->
                                        val list = JSONArray()
                                        value.lines().filter { it.isNotBlank() }.take(12).forEach { list.put(it.trim()) }
                                        updateObjectArray("slides", index) { it.put("bullets", list) }
                                    }, height = 130)
                                    EditorField(if (isRussian) "Заметки докладчика" else "Speaker notes", slide.optString("notes"), { value -> updateObjectArray("slides", index) { it.put("notes", value) } }, height = 100)
                                    OfficeImageEditor(
                                        image = slide.optJSONObject("image"),
                                        isRussian = isRussian,
                                        maximumWidth = 4.5f,
                                        defaultAlignment = "right",
                                        onImageSelected = { data -> updateObjectArray("slides", index) { it.put("image", JSONObject().put("data", data).put("alt", slide.optString("title")).put("width", 3.8).put("alignment", "right").put("crop", false)) } },
                                        onImageUpdate = { key, value -> updateObjectArray("slides", index) { item -> val image = item.optJSONObject("image") ?: JSONObject(); image.put(key, value); item.put("image", image) } },
                                        onRemove = { updateObjectArray("slides", index) { it.put("image", JSONObject()) } }
                                    )
                                    val elements = slide.optJSONArray("elements") ?: JSONArray()
                                    SlideFreeformCanvas(index, elements, isRussian) { elementIndex, updated ->
                                        updateSlideElement(index, elementIndex) { target ->
                                            target.put("x", updated.optDouble("x", 1.0))
                                            target.put("y", updated.optDouble("y", 1.0))
                                            target.put("width", updated.optDouble("width", 4.0))
                                            target.put("height", updated.optDouble("height", 1.0))
                                        }
                                    }
                                    Text(if (isRussian) "Свободные элементы и слои" else "Freeform elements & layers", color = EditorAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text(if (isRussian) "Координаты и размеры задаются в дюймах. Верхний элемент списка находится выше в порядке слоёв." else "Position and size use inches. Items later in the list are rendered above earlier layers.", color = EditorMuted, fontSize = 9.sp)
                                    (0 until elements.length()).forEach { elementIndex ->
                                        val element = elements.optJSONObject(elementIndex) ?: JSONObject()
                                        EditorCard {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text((if (isRussian) "Слой " else "Layer ") + (elementIndex + 1) + " · " + element.optString("type", "text"), color = EditorText, modifier = Modifier.weight(1f), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                                EditorAction("↑") { moveSlideElement(index, elementIndex, -1) }
                                                EditorAction("↓") { moveSlideElement(index, elementIndex, 1) }
                                                EditorAction(if (isRussian) "Удалить" else "Remove") { removeSlideElement(index, elementIndex) }
                                            }
                                            val elementType = element.optString("type", "text")
                                            val elementTypes = listOf("text", "rectangle", "ellipse", "line")
                                            EditorAction((if (isRussian) "Тип: " else "Type: ") + elementType) {
                                                updateSlideElement(index, elementIndex) { it.put("type", elementTypes[(elementTypes.indexOf(elementType).coerceAtLeast(0) + 1) % elementTypes.size]) }
                                            }
                                            EditorField(if (isRussian) "Текст / подпись" else "Text / label", element.optString("text"), { value -> updateSlideElement(index, elementIndex) { it.put("text", value.take(2000)) } }, height = 66)
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Box(Modifier.weight(1f)) { EditorField("X (in)", element.optDouble("x", 1.0).toString(), { value -> value.toDoubleOrNull()?.let { updateSlideElement(index, elementIndex) { item -> item.put("x", it) } } }, height = 54) }
                                                Box(Modifier.weight(1f)) { EditorField("Y (in)", element.optDouble("y", 1.0).toString(), { value -> value.toDoubleOrNull()?.let { updateSlideElement(index, elementIndex) { item -> item.put("y", it) } } }, height = 54) }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Box(Modifier.weight(1f)) { EditorField(if (isRussian) "Ширина (in)" else "Width (in)", element.optDouble("width", 4.0).toString(), { value -> value.toDoubleOrNull()?.let { updateSlideElement(index, elementIndex) { item -> item.put("width", it) } } }, height = 54) }
                                                Box(Modifier.weight(1f)) { EditorField(if (isRussian) "Высота (in)" else "Height (in)", element.optDouble("height", 1.0).toString(), { value -> value.toDoubleOrNull()?.let { updateSlideElement(index, elementIndex) { item -> item.put("height", it) } } }, height = 54) }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Box(Modifier.weight(1f)) { EditorField(if (isRussian) "Заливка HEX" else "Fill HEX", element.optString("fill", "B88CFF"), { value -> updateSlideElement(index, elementIndex) { it.put("fill", value.trim().removePrefix("#").uppercase().take(6)) } }, height = 54) }
                                                Box(Modifier.weight(1f)) { EditorField(if (isRussian) "Цвет текста HEX" else "Text HEX", element.optString("textColor", "24202A"), { value -> updateSlideElement(index, elementIndex) { it.put("textColor", value.trim().removePrefix("#").uppercase().take(6)) } }, height = 54) }
                                            }
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                                val fontSize = element.optInt("fontSize", 20).coerceIn(8, 72)
                                                EditorAction("−") { updateSlideElement(index, elementIndex) { it.put("fontSize", (fontSize - 1).coerceAtLeast(8)) } }
                                                Text("$fontSize pt", color = EditorText, fontSize = 9.sp)
                                                EditorAction("+") { updateSlideElement(index, elementIndex) { it.put("fontSize", (fontSize + 1).coerceAtMost(72)) } }
                                                val bold = element.optBoolean("bold", false)
                                                EditorAction(if (bold) "B" else "b") { updateSlideElement(index, elementIndex) { it.put("bold", !bold) } }
                                                val alignment = element.optString("alignment", "left")
                                                EditorAction((if (isRussian) "Выравнивание: " else "Align: ") + alignment) { updateSlideElement(index, elementIndex) { it.put("alignment", when (alignment) { "left" -> "center"; "center" -> "right"; else -> "left" }) } }
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        EditorAction(if (isRussian) "+ Текст" else "+ Text") { addSlideElement(index, "text") }
                                        EditorAction(if (isRussian) "+ Прямоугольник" else "+ Rectangle") { addSlideElement(index, "rectangle") }
                                        EditorAction(if (isRussian) "+ Эллипс" else "+ Ellipse") { addSlideElement(index, "ellipse") }
                                        EditorAction(if (isRussian) "+ Линия" else "+ Line") { addSlideElement(index, "line") }
                                    }
                                    val slideTable = slide.optJSONObject("table") ?: JSONObject()
                                    val slideTableHeaders = slideTable.optJSONArray("headers") ?: JSONArray()
                                    Text(if (isRussian) "Редактируемая таблица PowerPoint" else "Editable PowerPoint table", color = EditorAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                    if (slideTableHeaders.length() == 0) {
                                        EditorAction(if (isRussian) "+ Добавить таблицу на слайд" else "+ Add slide table") {
                                            updateObjectArray("slides", index) { it.put("table", JSONObject().put("headers", JSONArray().put("Показатель").put("Значение")).put("rows", JSONArray().put(JSONArray().put("Пример").put("100")))) }
                                        }
                                    } else {
                                        EditorField(if (isRussian) "Заголовки через Tab (до 8)" else "Headers separated by Tab (up to 8)", (0 until slideTableHeaders.length()).joinToString("\t") { slideTableHeaders.optString(it) }, { value ->
                                            val headers = JSONArray()
                                            value.split('\t').take(8).forEach { headers.put(it) }
                                            updateObjectArray("slides", index) { slide ->
                                                val table = slide.optJSONObject("table") ?: JSONObject()
                                                table.put("headers", headers)
                                                slide.put("table", table)
                                            }
                                        }, height = 58)
                                        val slideTableRows = slideTable.optJSONArray("rows") ?: JSONArray()
                                        EditorField(if (isRussian) "Строки таблицы — строка на запись, Tab между ячейками" else "Table rows — one record per line, Tab between cells", (0 until slideTableRows.length()).joinToString("\n") { rowIndex ->
                                            val row = slideTableRows.optJSONArray(rowIndex) ?: JSONArray()
                                            (0 until row.length()).joinToString("\t") { row.optString(it) }
                                        }, { value ->
                                            val rows = JSONArray()
                                            value.lines().filter { it.isNotBlank() }.take(20).forEach { line ->
                                                val row = JSONArray()
                                                line.split('\t').take(8).forEach { row.put(it) }
                                                rows.put(row)
                                            }
                                            updateObjectArray("slides", index) { slide ->
                                                val table = slide.optJSONObject("table") ?: JSONObject()
                                                table.put("rows", rows)
                                                slide.put("table", table)
                                            }
                                        }, height = 110)
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            EditorAction(if (slideTable.optBoolean("bandedRows", true)) (if (isRussian) "✓ Чередование" else "✓ Banded") else (if (isRussian) "Чередование" else "Banded")) {
                                                updateObjectArray("slides", index) { slide ->
                                                    val table = slide.optJSONObject("table") ?: JSONObject()
                                                    table.put("bandedRows", !slideTable.optBoolean("bandedRows", true))
                                                    slide.put("table", table)
                                                }
                                            }
                                            EditorAction(if (isRussian) "Удалить таблицу" else "Remove table") {
                                                updateObjectArray("slides", index) { it.put("table", JSONObject()) }
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Box(Modifier.weight(1f)) {
                                                EditorField(if (isRussian) "Заливка заголовка" else "Header fill", slideTable.optString("headerFill", "4A2870"), { value ->
                                                    updateObjectArray("slides", index) { slide -> val table = slide.optJSONObject("table") ?: JSONObject(); table.put("headerFill", value.trim().removePrefix("#").uppercase().take(6)); slide.put("table", table) }
                                                }, height = 48)
                                            }
                                            Box(Modifier.weight(1f)) {
                                                EditorField(if (isRussian) "Цвет текста" else "Text color", slideTable.optString("headerTextColor", "FFFFFF"), { value ->
                                                    updateObjectArray("slides", index) { slide -> val table = slide.optJSONObject("table") ?: JSONObject(); table.put("headerTextColor", value.trim().removePrefix("#").uppercase().take(6)); slide.put("table", table) }
                                                }, height = 48)
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Box(Modifier.weight(1f)) {
                                                EditorField(if (isRussian) "Заливка строк" else "Band fill", slideTable.optString("bandFill", "F3EFF8"), { value ->
                                                    updateObjectArray("slides", index) { slide -> val table = slide.optJSONObject("table") ?: JSONObject(); table.put("bandFill", value.trim().removePrefix("#").uppercase().take(6)); slide.put("table", table) }
                                                }, height = 48)
                                            }
                                            Box(Modifier.weight(1f)) {
                                                EditorField(if (isRussian) "Границы" else "Borders", slideTable.optString("borderColor", "D8D0E2"), { value ->
                                                    updateObjectArray("slides", index) { slide -> val table = slide.optJSONObject("table") ?: JSONObject(); table.put("borderColor", value.trim().removePrefix("#").uppercase().take(6)); slide.put("table", table) }
                                                }, height = 48)
                                            }
                                        }
                                    }
                                    val design = slide.optJSONObject("design") ?: JSONObject()
                                    val layouts = listOf("title_content", "title_only", "section_header", "blank")
                                    val layoutLabels = if (isRussian) listOf("Заголовок + содержимое", "Только заголовок", "Разделитель", "Пустой") else listOf("Title + content", "Title only", "Section header", "Blank")
                                    val layout = design.optString("layout", "title_content")
                                    val layoutIndex = layouts.indexOf(layout).coerceAtLeast(0)
                                    Text(if (isRussian) "Макет слайда" else "Slide layout", color = EditorAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                    EditorAction(layoutLabels[layoutIndex]) {
                                        updateSlideDesign(index, "layout", layouts[(layoutIndex + 1) % layouts.size])
                                    }
                                    Text(if (isRussian) "Оформление" else "Appearance", color = EditorAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                    EditorField(if (isRussian) "Фон HEX (например F4F0FF)" else "Background HEX (e.g. F4F0FF)", design.optString("background", "F4F0FF"), { value -> updateSlideDesign(index, "background", value.trim().removePrefix("#").uppercase().take(6)) })
                                    EditorField(if (isRussian) "Цвет заголовка HEX" else "Title color HEX", design.optString("titleColor", "4A2870"), { value -> updateSlideDesign(index, "titleColor", value.trim().removePrefix("#").uppercase().take(6)) })
                                    EditorField(if (isRussian) "Цвет текста HEX" else "Body color HEX", design.optString("textColor", "24202A"), { value -> updateSlideDesign(index, "textColor", value.trim().removePrefix("#").uppercase().take(6)) })
                                    val titleSize = design.optInt("titleSize", 28).coerceIn(18, 48)
                                    val bodySize = design.optInt("bodySize", 18).coerceIn(12, 32)
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(if (isRussian) "Заголовок" else "Title", color = EditorMuted, fontSize = 9.sp)
                                        EditorAction("−") { updateSlideDesign(index, "titleSize", (titleSize - 1).coerceAtLeast(18)) }
                                        Text("$titleSize pt", color = EditorText, fontSize = 9.sp)
                                        EditorAction("+") { updateSlideDesign(index, "titleSize", (titleSize + 1).coerceAtMost(48)) }
                                        Text(if (isRussian) "Текст" else "Body", color = EditorMuted, fontSize = 9.sp)
                                        EditorAction("−") { updateSlideDesign(index, "bodySize", (bodySize - 1).coerceAtLeast(12)) }
                                        Text("$bodySize pt", color = EditorText, fontSize = 9.sp)
                                        EditorAction("+") { updateSlideDesign(index, "bodySize", (bodySize + 1).coerceAtMost(32)) }
                                    }
                                    val titleItalic = design.optBoolean("titleItalic", false)
                                    val bodyBold = design.optBoolean("bodyBold", false)
                                    val bodyItalic = design.optBoolean("bodyItalic", false)
                                    val titleAlignment = design.optString("titleAlignment", "left")
                                    val bodyAlignment = design.optString("bodyAlignment", "left")
                                    val alignments = listOf("left", "center", "right")
                                    val alignLabels = if (isRussian) listOf("Слева", "По центру", "Справа") else listOf("Left", "Center", "Right")
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        EditorAction(if (titleItalic) "Заголовок: I" else "Заголовок: обычный") { updateSlideDesign(index, "titleItalic", !titleItalic) }
                                        EditorAction(if (bodyBold) "Текст: B" else "Текст: b") { updateSlideDesign(index, "bodyBold", !bodyBold) }
                                        EditorAction(if (bodyItalic) "Текст: I" else "Текст: i") { updateSlideDesign(index, "bodyItalic", !bodyItalic) }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        val titleAlignIndex = alignments.indexOf(titleAlignment).coerceAtLeast(0)
                                        val bodyAlignIndex = alignments.indexOf(bodyAlignment).coerceAtLeast(0)
                                        EditorAction((if (isRussian) "Заголовок · " else "Title · ") + alignLabels[titleAlignIndex]) {
                                            updateSlideDesign(index, "titleAlignment", alignments[(titleAlignIndex + 1) % alignments.size])
                                        }
                                        EditorAction((if (isRussian) "Текст · " else "Body · ") + alignLabels[bodyAlignIndex]) {
                                            updateSlideDesign(index, "bodyAlignment", alignments[(bodyAlignIndex + 1) % alignments.size])
                                        }
                                    }
                                    val previewBackground = runCatching { Color(android.graphics.Color.parseColor("#" + design.optString("background", "F4F0FF"))) }.getOrElse { Color(0xFFF4F0FF) }
                                    val previewTitleColor = runCatching { Color(android.graphics.Color.parseColor("#" + design.optString("titleColor", "4A2870"))) }.getOrElse { Color(0xFF4A2870) }
                                    val previewTextColor = runCatching { Color(android.graphics.Color.parseColor("#" + design.optString("textColor", "24202A"))) }.getOrElse { Color(0xFF24202A) }
                                    Column(Modifier.fillMaxWidth().padding(4.dp).background(previewBackground, RoundedCornerShape(10.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                        Text(if (isRussian) "Предпросмотр слайда" else "Slide preview", color = previewTitleColor, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                                        Text(slide.optString("title"), color = previewTitleColor, fontSize = (titleSize / 2).coerceIn(10, 22).sp, fontWeight = FontWeight.Bold, fontStyle = if (titleItalic) androidx.compose.ui.text.font.FontStyle.Italic else androidx.compose.ui.text.font.FontStyle.Normal, textAlign = when (titleAlignment) { "center" -> androidx.compose.ui.text.style.TextAlign.Center; "right" -> androidx.compose.ui.text.style.TextAlign.End; else -> androidx.compose.ui.text.style.TextAlign.Start }, modifier = Modifier.fillMaxWidth())
                                        (0 until minOf(3, bullets.length())).forEach { bulletIndex ->
                                            val bullet = bullets.optString(bulletIndex)
                                            Text("• $bullet", color = previewTextColor, fontSize = (bodySize / 2).coerceIn(8, 16).sp, fontWeight = if (bodyBold) FontWeight.Bold else FontWeight.Normal, fontStyle = if (bodyItalic) androidx.compose.ui.text.font.FontStyle.Italic else androidx.compose.ui.text.font.FontStyle.Normal, textAlign = when (bodyAlignment) { "center" -> androidx.compose.ui.text.style.TextAlign.Center; "right" -> androidx.compose.ui.text.style.TextAlign.End; else -> androidx.compose.ui.text.style.TextAlign.Start }, modifier = Modifier.fillMaxWidth())
                                        }
                                    }
                                    val charts = slide.optJSONArray("charts") ?: JSONArray()
                                    Text(if (isRussian) "Диаграммы" else "Charts", color = EditorAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    (0 until charts.length()).forEach { chartIndex ->
                                        val chart = charts.optJSONObject(chartIndex) ?: JSONObject()
                                        EditorCard {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(if (isRussian) "Диаграмма ${chartIndex + 1}" else "Chart ${chartIndex + 1}", color = EditorText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                                EditorAction(if (isRussian) "Удалить" else "Remove") { removeSlideChart(index, chartIndex) }
                                            }
                                            val chartTypes = listOf("bar", "line", "pie")
                                            val chartLabels = if (isRussian) listOf("Столбчатая", "Линейная", "Круговая") else listOf("Column", "Line", "Pie")
                                            val chartType = chart.optString("type", "bar")
                                            val chartTypeIndex = chartTypes.indexOf(chartType).coerceAtLeast(0)
                                            EditorAction((if (isRussian) "Тип: " else "Type: ") + chartLabels[chartTypeIndex]) {
                                                updateSlideChart(index, chartIndex) { it.put("type", chartTypes[(chartTypeIndex + 1) % chartTypes.size]) }
                                            }
                                            EditorField(if (isRussian) "Название диаграммы" else "Chart title", chart.optString("title"), { value -> updateSlideChart(index, chartIndex) { it.put("title", value) } })
                                            val categories = chart.optJSONArray("categories") ?: JSONArray()
                                            EditorField(if (isRussian) "Категории через запятую" else "Categories separated by commas", (0 until categories.length()).joinToString(", ") { categories.optString(it) }, { value ->
                                                val values = JSONArray()
                                                value.split(",").map { it.trim() }.filter { it.isNotBlank() }.take(20).forEach { values.put(it) }
                                                updateSlideChart(index, chartIndex) { it.put("categories", values) }
                                            }, height = 70)
                                            val series = chart.optJSONArray("series") ?: JSONArray()
                                            (0 until series.length()).forEach { seriesIndex ->
                                                val item = series.optJSONObject(seriesIndex) ?: JSONObject()
                                                Text(if (isRussian) "Ряд данных ${seriesIndex + 1}" else "Data series ${seriesIndex + 1}", color = EditorMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                                                EditorField(if (isRussian) "Название ряда" else "Series name", item.optString("name"), { value -> updateChartSeries(index, chartIndex, seriesIndex) { it.put("name", value) } }, height = 54)
                                                val numbers = item.optJSONArray("values") ?: JSONArray()
                                                EditorField(if (isRussian) "Числа через запятую" else "Numbers separated by commas", (0 until numbers.length()).joinToString(", ") { numbers.optString(it) }, { value ->
                                                    val parsed = JSONArray()
                                                    value.split(",").map { it.trim() }.filter { it.isNotBlank() }.take(20).forEach { token -> token.toDoubleOrNull()?.let { parsed.put(it) } }
                                                    updateChartSeries(index, chartIndex, seriesIndex) { it.put("values", parsed) }
                                                }, height = 70)
                                            }
                                            EditorAction(if (isRussian) "+ Добавить ряд" else "+ Add series") { addChartSeries(index, chartIndex) }
                                            if (categories.length() == 0 || series.length() == 0 || (0 until series.length()).any { (series.optJSONObject(it)?.optJSONArray("values")?.length() ?: 0) != categories.length() }) {
                                                Text(if (isRussian) "Количество значений в каждом ряду должно совпадать с количеством категорий." else "Each series must have the same number of values as categories.", color = Color(0xFFFFB4AB), fontSize = 9.sp)
                                            }
                                        }
                                    }
                                    EditorAction(if (isRussian) "+ Добавить диаграмму" else "+ Add chart") { addSlideChart(index) }
                                }
                            }
                            EditorAction(if (isRussian) "+ Добавить слайд" else "+ Add slide") { addObject("slides", JSONObject().put("title", if (isRussian) "Новый слайд" else "New slide").put("bullets", JSONArray()).put("notes", "").put("design", JSONObject().put("layout", "title_content"))) }
                        }
                        "tables" -> {
                            (0 until tables.length()).forEach { index ->
                                val table = tables.optJSONObject(index) ?: JSONObject()
                                EditorCard {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (isRussian) "Таблица ${index + 1}" else "Table ${index + 1}", color = EditorAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        EditorAction("↑") { moveObject("tables", index, -1) }
                                        EditorAction("↓") { moveObject("tables", index, 1) }
                                        EditorAction(if (isRussian) "Удалить" else "Remove") { removeObject("tables", index) }
                                    }
                                    EditorField(if (isRussian) "Название таблицы" else "Table name", table.optString("name"), { value -> updateObjectArray("tables", index) { it.put("name", value) } })
                                    val tableAlignment = table.optString("alignment", "left")
                                    val alignments = listOf("left", "center", "right")
                                    val alignLabels = if (isRussian) listOf("Слева", "По центру", "Справа") else listOf("Left", "Center", "Right")
                                    val alignmentIndex = alignments.indexOf(tableAlignment).coerceAtLeast(0)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        EditorAction((if (isRussian) "Выравнивание: " else "Alignment: ") + alignLabels[alignmentIndex]) {
                                            updateObjectArray("tables", index) { it.put("alignment", alignments[(alignmentIndex + 1) % alignments.size]) }
                                        }
                                        EditorAction(if (table.optBoolean("bandedRows", true)) (if (isRussian) "✓ Чередование строк" else "✓ Banded rows") else (if (isRussian) "Чередование строк" else "Banded rows")) {
                                            updateObjectArray("tables", index) { it.put("bandedRows", !table.optBoolean("bandedRows", true)) }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(Modifier.weight(1f)) {
                                            EditorField(if (isRussian) "Заливка заголовка HEX" else "Header fill HEX", table.optString("headerFill", "4A2870"), { value -> updateObjectArray("tables", index) { it.put("headerFill", value.trim().removePrefix("#").uppercase().take(6)) } }, height = 48)
                                        }
                                        Box(Modifier.weight(1f)) {
                                            EditorField(if (isRussian) "Цвет текста HEX" else "Header text HEX", table.optString("headerTextColor", "FFFFFF"), { value -> updateObjectArray("tables", index) { it.put("headerTextColor", value.trim().removePrefix("#").uppercase().take(6)) } }, height = 48)
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(Modifier.weight(1f)) {
                                            EditorField(if (isRussian) "Цвет чётных строк HEX" else "Band fill HEX", table.optString("bandFill", "F3EFF8"), { value -> updateObjectArray("tables", index) { it.put("bandFill", value.trim().removePrefix("#").uppercase().take(6)) } }, height = 48)
                                        }
                                        Box(Modifier.weight(1f)) {
                                            EditorField(if (isRussian) "Цвет границ HEX" else "Border HEX", table.optString("borderColor", "D8D0E2"), { value -> updateObjectArray("tables", index) { it.put("borderColor", value.trim().removePrefix("#").uppercase().take(6)) } }, height = 48)
                                        }
                                    }
                                    val headers = table.optJSONArray("headers") ?: JSONArray()
                                    EditorField(if (isRussian) "Заголовки столбцов — через Tab" else "Column headers — separated by Tab", (0 until headers.length()).joinToString("\t") { headers.optString(it) }, { value ->
                                        val list = JSONArray()
                                        value.split('\t').take(16).forEach { list.put(it) }
                                        updateObjectArray("tables", index) { it.put("headers", list) }
                                    })
                                    val rows = table.optJSONArray("rows") ?: JSONArray()
                                    EditorField(if (isRussian) "Строки — одна строка на запись, ячейки через Tab" else "Rows — one record per line, cells separated by Tab", (0 until rows.length()).joinToString("\n") { rowIndex ->
                                        val row = rows.optJSONArray(rowIndex) ?: JSONArray()
                                        (0 until row.length()).joinToString("\t") { row.optString(it) }
                                    }, { value ->
                                        val list = JSONArray()
                                        value.lines().filter { it.isNotBlank() }.take(100).forEach { line ->
                                            val row = JSONArray()
                                            line.split('\t').take(16).forEach { row.put(it) }
                                            list.put(row)
                                        }
                                        updateObjectArray("tables", index) { it.put("rows", list) }
                                    }, height = 160)
                                }
                            }
                            EditorAction(if (isRussian) "+ Добавить таблицу" else "+ Add table") { addObject("tables", JSONObject().put("name", "Table ${tables.length() + 1}").put("headers", JSONArray()).put("rows", JSONArray())) }
                        }
                        "sheets" -> {
                            (0 until sheets.length()).forEach { index ->
                                val sheet = sheets.optJSONObject(index) ?: JSONObject()
                                EditorCard {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (isRussian) "Лист ${index + 1}" else "Sheet ${index + 1}", color = EditorAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        EditorAction("↑") { moveObject("sheets", index, -1) }
                                        EditorAction("↓") { moveObject("sheets", index, 1) }
                                        EditorAction(if (isRussian) "Удалить" else "Remove") { removeObject("sheets", index) }
                                    }
                                    EditorField(if (isRussian) "Имя листа" else "Sheet name", sheet.optString("name"), { value -> updateObjectArray("sheets", index) { it.put("name", value.take(31)) } })
                                    val rows = sheet.optJSONArray("rows") ?: JSONArray()
                                    var selectedCell by remember(index) { mutableStateOf("A1") }
                                    val selectedColumn = selectedCell.takeWhile { it.isLetter() }.fold(0) { acc, ch -> acc * 26 + (ch.uppercaseChar() - 'A' + 1) } - 1
                                    val selectedRow = selectedCell.dropWhile { it.isLetter() }.toIntOrNull()?.minus(1) ?: 0
                                    Text(if (isRussian) "Таблица — нажмите ячейку, чтобы изменить её" else "Spreadsheet — tap a cell to edit it", color = EditorAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        (0 until 8).forEach { col ->
                                            val letter = ('A'.code + col).toChar().toString()
                                            Surface(color = EditorPanel, shape = RoundedCornerShape(6.dp), modifier = Modifier.width(72.dp).height(28.dp)) {
                                                Box(contentAlignment = Alignment.Center) { Text(letter, color = EditorMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                            }
                                        }
                                    }
                                    (0 until maxOf(rows.length(), 8).coerceAtMost(12)).forEach { rowIndex ->
                                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                            val row = rows.optJSONArray(rowIndex) ?: JSONArray()
                                            (0 until 8).forEach { col ->
                                                val address = ('A'.code + col).toChar().toString() + (rowIndex + 1)
                                                val value = row.optString(col)
                                                val selected = selectedCell == address
                                                Surface(
                                                    color = if (selected) EditorAccent.copy(alpha = 0.24f) else EditorPanel,
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier.width(72.dp).height(38.dp).clickable { selectedCell = address }
                                                ) {
                                                    if (selected) {
                                                        BasicTextField(
                                                            value = value,
                                                            onValueChange = { updateSheetCell(index, rowIndex, col, it) },
                                                            modifier = Modifier.fillMaxSize().padding(horizontal = 5.dp, vertical = 9.dp),
                                                            singleLine = true,
                                                            textStyle = androidx.compose.ui.text.TextStyle(color = Color(0xFF21152F), fontSize = 10.sp)
                                                        )
                                                    } else {
                                                        Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.padding(horizontal = 6.dp)) {
                                                            Text(value.ifBlank { " " }, color = EditorText, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        EditorAction(if (isRussian) "+ Строка" else "+ Row") {
                                            val updated = JSONArray()
                                            for (r in 0 until rows.length()) updated.put(rows.optJSONArray(r) ?: JSONArray())
                                            updated.put(JSONArray())
                                            updateObjectArray("sheets", index) { it.put("rows", updated) }
                                        }
                                        EditorAction(if (isRussian) "+ Столбец" else "+ Column") {
                                            val updated = JSONArray()
                                            for (r in 0 until rows.length()) {
                                                val oldRow = rows.optJSONArray(r) ?: JSONArray()
                                                val newRow = JSONArray()
                                                for (col in 0 until oldRow.length()) newRow.put(oldRow.opt(col))
                                                newRow.put("")
                                                updated.put(newRow)
                                            }
                                            if (updated.length() == 0) updated.put(JSONArray().put(""))
                                            updateObjectArray("sheets", index) { it.put("rows", updated) }
                                        }
                                    }
                                    Text(if (isRussian) "Выбрана ячейка $selectedCell" else "Selected cell $selectedCell", color = EditorMuted, fontSize = 9.sp)
                                    Text(if (isRussian) "Формулы, начинающиеся с =, сохраняются; пересчёт выполняет Excel. Для больших диапазонов можно вставить данные через TSV ниже." else "Formulas beginning with = are preserved; Excel recalculates them. For larger ranges, paste TSV below.", color = EditorMuted, fontSize = 9.sp)
                                    var tsvExpanded by remember(index) { mutableStateOf(false) }
                                    EditorAction(if (tsvExpanded) (if (isRussian) "Скрыть TSV" else "Hide TSV") else (if (isRussian) "Импорт / вставка TSV" else "Import / paste TSV")) { tsvExpanded = !tsvExpanded }
                                    if (tsvExpanded) {
                                        EditorField(if (isRussian) "Данные TSV" else "TSV data", (0 until rows.length()).joinToString("\n") { rowIndex ->
                                            val row = rows.optJSONArray(rowIndex) ?: JSONArray()
                                            (0 until row.length()).joinToString("\t") { row.optString(it) }
                                        }, { value ->
                                            val list = JSONArray()
                                            value.lines().take(500).forEach { line ->
                                                val newRow = JSONArray()
                                                line.split('\t').take(60).forEach { newRow.put(it) }
                                                list.put(newRow)
                                            }
                                            updateObjectArray("sheets", index) { it.put("rows", list) }
                                        }, height = 180)
                                    }
                                    val cellStyles = sheet.optJSONArray("cellStyles") ?: JSONArray()
                                    val activeCellStyle = (0 until cellStyles.length()).mapNotNull { cellStyles.optJSONObject(it) }.firstOrNull { it.optString("cell").equals(selectedCell.trim(), ignoreCase = true) } ?: JSONObject()
                                    Text((if (isRussian) "Формат выбранной ячейки: " else "Selected cell formatting: ") + selectedCell, color = EditorAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                        val cellBold = activeCellStyle.optBoolean("bold", false)
                                        val cellItalic = activeCellStyle.optBoolean("italic", false)
                                        EditorAction(if (cellBold) "B" else "b") { updateCellStyle(index, selectedCell, "bold", !cellBold) }
                                        EditorAction(if (cellItalic) "I" else "i") { updateCellStyle(index, selectedCell, "italic", !cellItalic) }
                                        val cellSize = activeCellStyle.optInt("fontSize", 11).coerceIn(8, 36)
                                        EditorAction("−") { updateCellStyle(index, selectedCell, "fontSize", (cellSize - 1).coerceAtLeast(8)) }
                                        Text("$cellSize pt", color = EditorText, fontSize = 9.sp)
                                        EditorAction("+") { updateCellStyle(index, selectedCell, "fontSize", (cellSize + 1).coerceAtMost(36)) }
                                    }
                                    EditorField(if (isRussian) "Формат числа (например 0.00 или 0%)" else "Number format (e.g. 0.00 or 0%)", activeCellStyle.optString("numberFormat", "General"), { updateCellStyle(index, selectedCell, "numberFormat", it.take(64)) })
                                    val dataTypes = listOf("auto", "text", "number", "date", "formula")
                                    val currentType = activeCellStyle.optString("dataType", "auto")
                                    EditorAction((if (isRussian) "Тип данных: " else "Data type: ") + currentType) {
                                        val next = dataTypes[(dataTypes.indexOf(currentType).coerceAtLeast(0) + 1) % dataTypes.size]
                                        updateCellStyle(index, selectedCell, "dataType", next)
                                    }
                                    val alignments = listOf("left", "center", "right")
                                    val currentAlignment = activeCellStyle.optString("alignment", "left")
                                    EditorAction((if (isRussian) "Выравнивание: " else "Alignment: ") + currentAlignment) {
                                        val next = alignments[(alignments.indexOf(currentAlignment).coerceAtLeast(0) + 1) % alignments.size]
                                        updateCellStyle(index, selectedCell, "alignment", next)
                                    }
                                    EditorField(if (isRussian) "Цвет заливки HEX" else "Fill color HEX", activeCellStyle.optString("fillColor", "FFFFFF"), { updateCellStyle(index, selectedCell, "fillColor", it.trim().removePrefix("#").uppercase().take(6)) })
                                    EditorField(if (isRussian) "Цвет текста HEX" else "Font color HEX", activeCellStyle.optString("fontColor", "24202A"), { updateCellStyle(index, selectedCell, "fontColor", it.trim().removePrefix("#").uppercase().take(6)) })
                                    val sheetCharts = sheet.optJSONArray("charts") ?: JSONArray()
                                    Text(if (isRussian) "Диаграммы листа" else "Sheet charts", color = EditorAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    (0 until sheetCharts.length()).forEach { chartIndex ->
                                        val chart = sheetCharts.optJSONObject(chartIndex) ?: JSONObject()
                                        EditorCard {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(if (isRussian) "Диаграмма ${chartIndex + 1}" else "Chart ${chartIndex + 1}", color = EditorText, modifier = Modifier.weight(1f), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                                EditorAction(if (isRussian) "Удалить" else "Remove") { removeSheetChart(index, chartIndex) }
                                            }
                                            val chartTypes = listOf("bar", "line", "pie")
                                            val currentChartType = chart.optString("type", "bar")
                                            val typeIndex = chartTypes.indexOf(currentChartType).coerceAtLeast(0)
                                            EditorAction((if (isRussian) "Тип: " else "Type: ") + chartTypes[typeIndex]) {
                                                updateSheetChart(index, chartIndex) { it.put("type", chartTypes[(typeIndex + 1) % chartTypes.size]) }
                                            }
                                            EditorField(if (isRussian) "Название диаграммы" else "Chart title", chart.optString("title", "Chart"), { value -> updateSheetChart(index, chartIndex) { it.put("title", value) } })
                                            EditorField(if (isRussian) "Столбец категорий" else "Category column", chart.optString("categoryColumn", "A"), { value -> updateSheetChart(index, chartIndex) { it.put("categoryColumn", value.trim().uppercase().take(2)) } }, height = 52)
                                            val valueColumns = chart.optJSONArray("valueColumns") ?: JSONArray().put("B")
                                            EditorField(if (isRussian) "Столбцы значений через запятую" else "Value columns separated by commas", (0 until valueColumns.length()).joinToString(", ") { valueColumns.optString(it) }, { value ->
                                                val columns = JSONArray()
                                                value.split(",").map { it.trim().uppercase() }.filter { it.matches(Regex("[A-Z]{1,2}")) }.take(6).forEach { columns.put(it) }
                                                updateSheetChart(index, chartIndex) { it.put("valueColumns", columns) }
                                            }, height = 60)
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                                EditorField(if (isRussian) "Строка заголовков" else "Header row", chart.optInt("headerRow", 1).toString(), { value -> value.toIntOrNull()?.let { updateSheetChart(index, chartIndex) { chart -> chart.put("headerRow", it) } } }, height = 52)
                                                EditorField(if (isRussian) "Первая строка данных" else "First data row", chart.optInt("firstDataRow", 2).toString(), { value -> value.toIntOrNull()?.let { updateSheetChart(index, chartIndex) { chart -> chart.put("firstDataRow", it) } } }, height = 52)
                                                EditorField(if (isRussian) "Последняя строка" else "Last data row", chart.optInt("lastDataRow", maxOf(2, rows.length())).toString(), { value -> value.toIntOrNull()?.let { updateSheetChart(index, chartIndex) { chart -> chart.put("lastDataRow", it) } } }, height = 52)
                                            }
                                            WorkbookChartPreview(chart, rows, isRussian)
                                        }
                                    }
                                    EditorAction(if (isRussian) "+ Добавить диаграмму" else "+ Add chart") { addSheetChart(index) }
                                }
                            }
                            EditorAction(if (isRussian) "+ Добавить лист" else "+ Add sheet") { addObject("sheets", JSONObject().put("name", "Sheet ${sheets.length() + 1}").put("rows", JSONArray())) }
                        }
                        "sources" -> {
                            val citationStyle = content.optString("citationStyle", "apa")
                            OfficeResearchSourcePicker(
                                isRussian = isRussian,
                                citationStyle = citationStyle,
                                onStyleChange = { style -> mutate { it.put("citationStyle", style) } },
                                onInsert = { selected, inlineOnly ->
                                    if (inlineOnly) {
                                        mutate { root ->
                                            val sectionArray = root.optJSONArray("sections") ?: JSONArray()
                                            val sectionIndex = selectedCitationTarget.first.coerceIn(0, maxOf(0, sectionArray.length() - 1))
                                            val section = sectionArray.optJSONObject(sectionIndex)
                                            if (section != null) {
                                                val paragraphs = section.optJSONArray("body") ?: JSONArray()
                                                val paragraphIndex = selectedCitationTarget.second.coerceIn(0, maxOf(0, paragraphs.length() - 1))
                                                if (paragraphs.length() > 0) {
                                                    val existing = paragraphs.optString(paragraphIndex)
                                                    val markers = selected.joinToString(" ") { "{{cite:${it.doi}}}" }
                                                    paragraphs.put(paragraphIndex, (existing.trimEnd() + " " + markers).trim())
                                                    section.put("body", paragraphs)
                                                    section.put("bodyRuns", JSONArray())
                                                    sectionArray.put(sectionIndex, section)
                                                    root.put("sections", sectionArray)
                                                    val byDoi = linkedMapOf<String, JSONObject>()
                                                    val oldSources = root.optJSONArray("sources") ?: JSONArray()
                                                    for (i in 0 until oldSources.length()) oldSources.optJSONObject(i)?.let { byDoi[it.optString("doi").lowercase()] = JSONObject(it.toString()) }
                                                    selected.forEach { source ->
                                                        byDoi[source.doi.lowercase()] = JSONObject().put("title", source.title).put("authors", JSONArray(source.authors)).put("year", source.year).put("containerTitle", source.containerTitle).put("publisher", source.publisher).put("type", source.type).put("doi", source.doi).put("url", source.url).put("metadataVerified", source.metadataVerified).put("verificationProvider", source.verificationProvider)
                                                    }
                                                    root.put("sources", JSONArray(byDoi.values.toList()))
                                                }
                                            }
                                        }
                                    } else insertResearchSources(selected)
                                }
                            )
                        }
                        else -> {
                            val style = content.optJSONObject("style") ?: JSONObject()
                            var bold = style.optBoolean("bold", false)
                            var italic = style.optBoolean("italic", false)
                            var fontSize by remember(draft) { mutableStateOf(style.optInt("fontSize", 11).coerceIn(9, 18)) }
                            Text(if (isRussian) "Базовое форматирование документа" else "Document base formatting", color = EditorText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { mutate { root -> val s = root.optJSONObject("style") ?: JSONObject(); s.put("bold", !bold); root.put("style", s) } }, colors = ButtonDefaults.buttonColors(containerColor = if (bold) EditorAccent else EditorPanel, contentColor = if (bold) Color(0xFF21152F) else EditorText)) { Text("B", fontWeight = FontWeight.Bold) }
                                Button(onClick = { mutate { root -> val s = root.optJSONObject("style") ?: JSONObject(); s.put("italic", !italic); root.put("style", s) } }, colors = ButtonDefaults.buttonColors(containerColor = if (italic) EditorAccent else EditorPanel, contentColor = if (italic) Color(0xFF21152F) else EditorText)) { Text("I") }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                EditorAction("−") { fontSize = (fontSize - 1).coerceAtLeast(9); mutate { root -> val s = root.optJSONObject("style") ?: JSONObject(); s.put("fontSize", fontSize); root.put("style", s) } }
                                Text(if (isRussian) "Размер: $fontSize" else "Font size: $fontSize", color = EditorText, fontSize = 12.sp)
                                EditorAction("+") { fontSize = (fontSize + 1).coerceAtMost(18); mutate { root -> val s = root.optJSONObject("style") ?: JSONObject(); s.put("fontSize", fontSize); root.put("style", s) } }
                            }
                            Text(if (isRussian) "Это базовые параметры стиля, а не точное форматирование каждого фрагмента." else "These are base style settings, not per-run rich-text formatting.", color = EditorMuted, fontSize = 10.sp)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onDismiss, enabled = !saving, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = EditorPanel, contentColor = EditorText)) { Text(if (isRussian) "Отмена" else "Cancel") }
                    Button(onClick = { onSave(draft) }, enabled = !saving && content.optString("title").isNotBlank(), modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = EditorAccent, contentColor = Color(0xFF21152F))) {
                        Text(if (saving) { if (isRussian) "Сохраняем…" else "Saving…" } else { if (isRussian) "Сохранить версию" else "Save version" }, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}


@Composable
private fun OfficeImageEditor(
    image: JSONObject?,
    isRussian: Boolean,
    maximumWidth: Float,
    defaultAlignment: String,
    onImageSelected: (String) -> Unit,
    onImageUpdate: (String, Any) -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    var imageError by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            val encoded = compressOfficeImage(context, uri)
            if (encoded != null) {
                imageError = false
                onImageSelected(encoded)
            } else {
                imageError = true
            }
        }
    }
    val data = image?.optString("data").orEmpty()
    val width = image?.optDouble("width", if (maximumWidth > 5f) 4.5 else 3.8)?.toFloat()?.coerceIn(1.5f, maximumWidth) ?: if (maximumWidth > 5f) 4.5f else 3.8f
    val alignment = image?.optString("alignment", defaultAlignment) ?: defaultAlignment
    val crop = image?.optBoolean("crop", false) ?: false
    val preview = remember(data) {
        runCatching {
            val encoded = data.substringAfter(",", "")
            if (encoded.isBlank()) null else {
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }.getOrNull()
    }
    ColumnEditor {
        Text(if (isRussian) "Изображение" else "Image", color = EditorAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        if (imageError) {
            Text(if (isRussian) "Не удалось обработать файл. Выберите JPEG/PNG меньшего размера." else "Could not process this file. Choose a smaller JPEG/PNG image.", color = Color(0xFFFFB4AB), fontSize = 9.sp)
        }
        if (data.isBlank()) {
            EditorAction(if (isRussian) "+ Добавить из галереи" else "+ Add from gallery") { launcher.launch("image/*") }
        } else {
            if (preview != null) {
                Image(
                    bitmap = preview.asImageBitmap(),
                    contentDescription = image?.optString("alt").orEmpty(),
                    modifier = Modifier.fillMaxWidth().height(150.dp),
                    contentScale = if (crop) ContentScale.Crop else ContentScale.Fit
                )
            }
            EditorField(if (isRussian) "Описание изображения" else "Image description", image?.optString("alt").orEmpty(), { onImageUpdate("alt", it.take(180)) }, height = 52)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EditorAction("−") { onImageUpdate("width", (width - 0.25f).coerceAtLeast(1.5f).toDouble()) }
                Text((if (isRussian) "Ширина: " else "Width: ") + String.format("%.2f", width) + "″", color = EditorMuted, fontSize = 10.sp)
                EditorAction("+") { onImageUpdate("width", (width + 0.25f).coerceAtMost(maximumWidth).toDouble()) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                EditorAction((if (isRussian) "Позиция: " else "Position: ") + when (alignment) { "left" -> if (isRussian) "Слева" else "Left"; "center" -> if (isRussian) "По центру" else "Center"; else -> if (isRussian) "Справа" else "Right" }) {
                    onImageUpdate("alignment", when (alignment) { "left" -> "center"; "center" -> "right"; else -> "left" })
                }
                EditorAction(if (crop) (if (isRussian) "✓ Обрезка" else "✓ Crop") else (if (isRussian) "Обрезка" else "Crop")) { onImageUpdate("crop", !crop) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EditorAction(if (isRussian) "Заменить" else "Replace") { launcher.launch("image/*") }
                EditorAction(if (isRussian) "Удалить" else "Remove") { onRemove() }
            }
        }
    }
}


@Composable
private fun OfficeResearchSourcePicker(
    isRussian: Boolean,
    citationStyle: String,
    onStyleChange: (String) -> Unit,
    onInsert: (List<ResearchSourceDto>, Boolean) -> Unit
) {
    var sources by remember { mutableStateOf<List<ResearchSourceDto>>(emptyList()) }
    var selectedDois by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    suspend fun reload() {
        loading = true
        error = ""
        try {
            sources = ResearchApi.saved()
            selectedDois = selectedDois.intersect(sources.map { it.doi }.toSet())
        } catch (exception: Exception) {
            error = exception.message ?: if (isRussian) "Не удалось загрузить библиотеку." else "Could not load the library."
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(
            if (isRussian) "ИСТОЧНИКИ ИЗ RESEARCH" else "SAVED RESEARCH SOURCES",
            color = EditorAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold
        )
        Text(
            if (isRussian) "Выберите публикации из личной библиотеки. Они будут добавлены в библиографию DOCX, на слайды PPTX и в лист Sources для XLSX."
            else "Select publications from your library. They will be added to the DOCX bibliography, PPTX reference slides and the XLSX Sources sheet.",
            color = EditorMuted, fontSize = 10.sp, lineHeight = 15.sp
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (isRussian) "Стиль цитирования:" else "Citation style:", color = EditorMuted, fontSize = 10.sp)
            EditorAction(citationStyle.uppercase()) {
                val styles = listOf("apa", "mla", "chicago", "numeric")
                onStyleChange(styles[(styles.indexOf(citationStyle).coerceAtLeast(0) + 1) % styles.size])
            }
            Text(if (isRussian) "Нажмите на абзац во вкладке «Документ», чтобы выбрать место для цитаты." else "Tap a paragraph in the Document tab to choose where to insert a citation.", color = EditorMuted, fontSize = 9.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            EditorAction(if (isRussian) "Обновить" else "Refresh") { scope.launch { reload() } }
            Text(
                if (isRussian) "Выбрано: ${selectedDois.size}" else "Selected: ${selectedDois.size}",
                color = EditorMuted, fontSize = 10.sp
            )
        }
        if (loading) {
            Text(if (isRussian) "Загружаем источники…" else "Loading sources…", color = EditorMuted, fontSize = 11.sp)
        }
        if (error.isNotBlank()) {
            Text(error, color = Color(0xFFFFB4AB), fontSize = 10.sp)
        }
        if (!loading && sources.isEmpty() && error.isBlank()) {
            EditorCard {
                Text(
                    if (isRussian) "Библиотека пока пуста. Откройте вкладку Research, найдите публикации и сохраните их."
                    else "Your library is empty. Open Research, find publications and save them first.",
                    color = EditorMuted, fontSize = 11.sp, lineHeight = 16.sp
                )
            }
        }
        sources.forEach { source ->
            val selected = source.doi in selectedDois
            Card(
                modifier = Modifier.fillMaxWidth().clickable {
                    selectedDois = if (selected) selectedDois - source.doi else if (selectedDois.size < 100) selectedDois + source.doi else selectedDois
                },
                colors = CardDefaults.cardColors(containerColor = if (selected) EditorPanel.copy(alpha = 0.95f) else EditorBackground),
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) EditorAccent else EditorMuted.copy(alpha = 0.25f))
            ) {
                Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (selected) "✓" else "○", color = EditorAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(source.title, color = EditorText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    }
                    Text(source.authors.joinToString(", ").ifBlank { if (isRussian) "Авторы не указаны" else "Authors not listed" }, color = EditorMuted, fontSize = 9.sp, maxLines = 2)
                    Text(listOf(source.year, source.containerTitle.ifBlank { source.publisher }, source.doi).filter { it.isNotBlank() }.joinToString(" · "), color = EditorMuted, fontSize = 9.sp)
                    Text("✓ ${source.verificationProvider}", color = EditorAccent, fontSize = 8.sp)
                }
            }
        }
        Button(
            onClick = { onInsert(sources.filter { it.doi in selectedDois }, false) },
            enabled = selectedDois.isNotEmpty() && !loading,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = EditorAccent, contentColor = Color(0xFF21152F))
        ) {
            Text(if (isRussian) "Добавить в библиографию" else "Add to bibliography", fontWeight = FontWeight.Bold)
        }
        Button(
            onClick = { onInsert(sources.filter { it.doi in selectedDois }, true) },
            enabled = selectedDois.isNotEmpty() && !loading,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = EditorPanel, contentColor = EditorText)
        ) {
            Text(if (isRussian) "Вставить цитату в выбранный абзац" else "Insert citation into selected paragraph", fontWeight = FontWeight.Bold)
        }
    }
}

private fun compressOfficeImage(context: Context, uri: Uri): String? {
    val source = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val bytes = stream.readBytes()
            if (bytes.size > 18 * 1024 * 1024) return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }.getOrNull() ?: return null
    if (source.width < 1 || source.height < 1 || source.width.toLong() * source.height.toLong() > 30_000_000L) {
        source.recycle()
        return null
    }
    var bitmap = source
    while (true) {
        var encoded: ByteArray? = null
        for (quality in listOf(82, 72, 62, 52, 44)) {
            val output = java.io.ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
            if (output.size() <= 380_000) {
                encoded = output.toByteArray()
                break
            }
        }
        if (encoded != null) {
            if (bitmap !== source) bitmap.recycle()
            source.recycle()
            return "data:image/jpeg;base64," + Base64.encodeToString(encoded, Base64.NO_WRAP)
        }
        if (bitmap.width <= 640 || bitmap.height <= 640) break
        val scaled = Bitmap.createScaledBitmap(bitmap, (bitmap.width * 0.78f).toInt().coerceAtLeast(1), (bitmap.height * 0.78f).toInt().coerceAtLeast(1), true)
        if (bitmap !== source) bitmap.recycle()
        bitmap = scaled
    }
    if (bitmap !== source) bitmap.recycle()
    source.recycle()
    return null
}

@Composable
private fun EditorField(label: String, value: String, onChange: (String) -> Unit, height: Int = 58) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().height(height.dp),
        label = { Text(label, fontSize = 10.sp) },
        shape = RoundedCornerShape(11.dp),
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
            focusedTextColor = EditorText,
            unfocusedTextColor = EditorText,
            focusedBorderColor = EditorAccent,
            unfocusedBorderColor = EditorMuted.copy(alpha = 0.4f),
            focusedLabelColor = EditorAccent,
            unfocusedLabelColor = EditorMuted,
            cursorColor = EditorAccent
        ),
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp, lineHeight = 16.sp)
    )
}

@Composable
private fun EditorCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = EditorPanel), shape = RoundedCornerShape(13.dp)) {
        ColumnEditor(content)
    }
}

@Composable
private fun ColumnEditor(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun EditorAction(label: String, onClick: () -> Unit) {
    Text(label, color = EditorAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickableEditor(onClick).padding(5.dp))
}

private fun Modifier.clickableEditor(onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)
