package ai.nexora.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Dialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private val OfficeBackground = Color(0xFF171320)
private val OfficeCard = Color(0xFF211A2D)
private val OfficeText = Color(0xFFF7F2FF)
private val OfficeMuted = Color(0xFFAAA1B8)
private val OfficeAccent = Color(0xFFD1B5FF)

/**
 * Read-only Office preview backed by the exact structured source content saved with a project version.
 * This is intentionally not described as a binary DOCX/PPTX/XLSX renderer.
 */
@Composable
fun OfficePreviewDialog(
    contentJson: String,
    title: String,
    isRussian: Boolean,
    isBinaryArtifact: Boolean = false,
    onDismiss: () -> Unit
) {
    val source = remember(contentJson) { runCatching { JSONObject(contentJson) }.getOrNull() }
    val sections = source?.optJSONArray("sections").asObjects()
    val slides = source?.optJSONArray("slides").asObjects()
    val tables = source?.optJSONArray("tables").asObjects()
    val sheets = source?.optJSONArray("sheets").asObjects()
    val summary = source?.optString("summary").orEmpty()
    val documentTitle = source?.optString("title").orEmpty().ifBlank { title }
    val tabs = buildList {
        if (sections.isNotEmpty() || summary.isNotBlank()) add("document")
        if (slides.isNotEmpty()) add("slides")
        if (tables.isNotEmpty()) add("tables")
        if (sheets.isNotEmpty()) add("sheets")
    }
    var selectedTab by remember(contentJson) { mutableStateOf(tabs.firstOrNull() ?: "document") }
    var selectedSheet by remember(contentJson) { mutableStateOf(0) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().height(680.dp),
            color = OfficeBackground,
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (isRussian) "Office-просмотр" else "Office preview", color = OfficeAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(documentTitle, color = OfficeText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(if (isRussian) "Закрыть" else "Close", color = OfficeAccent, fontSize = 12.sp, modifier = Modifier.clickable { onDismiss() }.padding(8.dp))
                }
                Text(
                    if (isBinaryArtifact) { if (isRussian) "Данные извлечены непосредственно из загруженного файла Office. Формулы не пересчитываются." else "Content was extracted from the downloaded Office file. Formulas are not recalculated." } else { if (isRussian) "Предпросмотр построен из структурированного содержимого этой версии." else "Preview is based on the structured content saved with this version." },
                    color = OfficeMuted, fontSize = 10.sp, lineHeight = 14.sp
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    tabs.forEach { tab ->
                        val label = when (tab) {
                            "document" -> if (isRussian) "Документ" else "Document"
                            "slides" -> if (isRussian) "Слайды" else "Slides"
                            "tables" -> if (isRussian) "Таблицы" else "Tables"
                            else -> if (isRussian) "Книги" else "Workbooks"
                        }
                        Surface(
                            color = if (selectedTab == tab) OfficeAccent else OfficeCard,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.clickable { selectedTab = tab }.padding(0.dp)
                        ) {
                            Text(label, color = if (selectedTab == tab) Color(0xFF21152F) else OfficeText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp))
                        }
                    }
                }
                when (selectedTab) {
                    "slides" -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(slides.size) { index ->
                            val slide = slides[index]
                            OfficeCard {
                                Text(if (isRussian) "СЛАЙД ${index + 1}" else "SLIDE ${index + 1}", color = OfficeAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                Text(slide.optString("title"), color = OfficeText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                val bullets = slide.optJSONArray("bullets").asStrings()
                                bullets.forEach { Text("•  $it", color = OfficeMuted, fontSize = 12.sp, lineHeight = 18.sp) }
                                val notes = slide.optString("notes")
                                if (notes.isNotBlank()) {
                                    Text(if (isRussian) "Заметки докладчика" else "Speaker notes", color = OfficeAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    Text(notes, color = OfficeMuted, fontSize = 11.sp, lineHeight = 16.sp)
                                }
                            }
                        }
                    }
                    "tables" -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(tables.size) { index ->
                            val table = tables[index]
                            val headers = table.optJSONArray("headers").asStrings()
                            val rows = table.optJSONArray("rows").asArrays()
                            OfficeCard {
                                Text(table.optString("name").ifBlank { if (isRussian) "Таблица ${index + 1}" else "Table ${index + 1}" }, color = OfficeText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                if (headers.isNotEmpty()) OfficeGridRow(headers, header = true)
                                rows.forEach { row -> OfficeGridRow(row.asStrings(), header = false) }
                                if (headers.isEmpty() && rows.isEmpty()) Text(if (isRussian) "Нет строк" else "No rows", color = OfficeMuted, fontSize = 11.sp)
                            }
                        }
                    }
                    "sheets" -> {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                sheets.forEachIndexed { index, sheet ->
                                    val name = sheet.optString("name").ifBlank { "Sheet ${index + 1}" }
                                    Surface(color = if (selectedSheet == index) OfficeAccent else OfficeCard, shape = RoundedCornerShape(9.dp), modifier = Modifier.clickable { selectedSheet = index }) {
                                        Text(name, color = if (selectedSheet == index) Color(0xFF21152F) else OfficeText, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp))
                                    }
                                }
                            }
                            val rows = sheets.getOrNull(selectedSheet)?.optJSONArray("rows").asArrays()
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                items(rows.size) { rowIndex ->
                                    val values = rows[rowIndex].asStrings()
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        values.forEach { value ->
                                            val isFormula = value.trimStart().startsWith("=")
                                            Surface(color = if (rowIndex == 0) OfficeAccent.copy(alpha = 0.18f) else OfficeCard, shape = RoundedCornerShape(5.dp)) {
                                                Column(Modifier.width(118.dp).padding(7.dp)) {
                                                    if (isFormula) Text("fx", color = OfficeAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                                    Text(value, color = OfficeText, fontSize = 10.sp, lineHeight = 14.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            Text(if (isRussian) "Формулы показаны как сохранённый текст; вычисление выполняет Excel или совместимый редактор." else "Formulas are shown as saved; Excel or a compatible spreadsheet app performs calculation.", color = OfficeMuted, fontSize = 9.sp, lineHeight = 13.sp)
                        }
                    }
                    else -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            OfficeCard {
                                if (summary.isNotBlank()) Text(summary, color = OfficeMuted, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                        items(sections.size) { index ->
                            val section = sections[index]
                            OfficeCard {
                                Text(section.optString("heading"), color = OfficeText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                section.optJSONArray("body").asStrings().forEach { paragraph ->
                                    Text(paragraph, color = OfficeMuted, fontSize = 11.sp, lineHeight = 17.sp)
                                }
                            }
                        }
                        if (sections.isEmpty() && summary.isBlank()) item {
                            Text(if (isRussian) "В этой версии нет структурированного содержимого документа." else "This version has no structured document content.", color = OfficeMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OfficeCard(content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = OfficeCard), shape = RoundedCornerShape(13.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun OfficeGridRow(values: List<String>, header: Boolean) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        values.forEach { value ->
            Box(
                Modifier.width(112.dp).background(if (header) OfficeAccent.copy(alpha = 0.18f) else OfficeBackground, RoundedCornerShape(5.dp)).padding(7.dp)
            ) {
                Text(value, color = if (header) OfficeAccent else OfficeMuted, fontSize = 10.sp, fontWeight = if (header) FontWeight.Bold else FontWeight.Normal, lineHeight = 14.sp)
            }
        }
    }
}

private fun JSONArray?.asObjects(): List<JSONObject> =
    this?.let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it) } } ?: emptyList()

private fun JSONArray?.asStrings(): List<String> =
    this?.let { array -> (0 until array.length()).map { array.optString(it) } } ?: emptyList()

private fun JSONArray?.asArrays(): List<JSONArray> =
    this?.let { array -> (0 until array.length()).mapNotNull { array.optJSONArray(it) } } ?: emptyList()
