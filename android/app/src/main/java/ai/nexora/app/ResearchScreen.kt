package ai.nexora.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val ResearchCanvas = Color(0xFF0D0B13)
private val ResearchPanel = Color(0xFF171320)
private val ResearchAccent = Color(0xFFB58AFF)
private val ResearchBright = Color(0xFFD1B5FF)
private val ResearchPrimary = Color(0xFFF7F2FF)
private val ResearchMuted = Color(0xFFAAA1B8)
private val ResearchStroke = Color(0xFF393047)

@Composable
fun ResearchScreen(isRussian: Boolean) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ResearchSourceDto>>(emptyList()) }
    var saved by remember { mutableStateOf<List<ResearchSourceDto>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var savingDoi by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current

    LaunchedEffect(Unit) {
        runCatching { ResearchApi.saved() }.onSuccess { saved = it }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("RESEARCH", color = ResearchBright, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text(if (isRussian) "Научные источники" else "Research library", color = ResearchPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (isRussian) "Ищите публикации по теме, проверяйте DOI и собирайте собственную библиотеку источников."
                    else "Find publications by topic, verify DOI records and build your own source library.",
                    color = ResearchMuted, fontSize = 13.sp, lineHeight = 19.sp
                )
            }
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = ResearchPanel),
                shape = RoundedCornerShape(18.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, ResearchStroke)
            ) {
                Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (isRussian) "ПОИСК В CROSSREF" else "SEARCH CROSSREF", color = ResearchBright, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it; message = "" },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(if (isRussian) "Например: влияние ИИ на образование" else "e.g. impact of AI on education", color = ResearchMuted) },
                        minLines = 2,
                        shape = RoundedCornerShape(13.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = ResearchPrimary,
                            unfocusedTextColor = ResearchPrimary,
                            focusedBorderColor = ResearchAccent,
                            unfocusedBorderColor = ResearchStroke,
                            cursorColor = ResearchBright,
                            focusedContainerColor = ResearchCanvas,
                            unfocusedContainerColor = ResearchCanvas
                        )
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                isSearching = true
                                message = ""
                                try {
                                    results = ResearchApi.search(query.trim())
                                    if (results.isEmpty()) message = if (isRussian) "Crossref не вернул DOI-записей по этому запросу." else "Crossref returned no DOI-backed records for this query."
                                } catch (error: Exception) {
                                    message = error.message ?: if (isRussian) "Поиск временно недоступен." else "Search is temporarily unavailable."
                                } finally { isSearching = false }
                            }
                        },
                        enabled = query.trim().length >= 3 && !isSearching,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ResearchAccent, contentColor = Color(0xFF21152F))
                    ) {
                        Text(if (isSearching) (if (isRussian) "Ищем…" else "Searching…") else (if (isRussian) "⌕  Найти источники" else "⌕  Search sources"), fontWeight = FontWeight.Bold)
                    }
                    if (message.isNotBlank()) Text(message, color = ResearchMuted, fontSize = 12.sp)
                }
            }
        }
        if (results.isNotEmpty()) {
            item { ResearchSectionTitle(if (isRussian) "РЕЗУЛЬТАТЫ ПОИСКА" else "SEARCH RESULTS", results.size.toString()) }
            items(results, key = { it.doi }) { source ->
                ResearchSourceCard(
                    source = source,
                    isRussian = isRussian,
                    actionLabel = if (source.doi in saved.map { it.doi }) (if (isRussian) "Сохранено" else "Saved") else (if (savingDoi == source.doi) "…" else if (isRussian) "＋ Сохранить" else "＋ Save"),
                    onAction = {
                        if (source.doi !in saved.map { it.doi } && savingDoi.isBlank()) {
                            scope.launch {
                                savingDoi = source.doi
                                try {
                                    val verified = ResearchApi.save(source.doi)
                                    saved = (saved.filterNot { it.doi == verified.doi } + verified)
                                    message = if (isRussian) "Источник добавлен в библиотеку." else "Source added to your library."
                                } catch (error: Exception) {
                                    message = error.message ?: if (isRussian) "Не удалось сохранить источник." else "Could not save source."
                                } finally { savingDoi = "" }
                            }
                        }
                    },
                    onOpen = { runCatching { uriHandler.openUri(source.url) } }
                )
            }
        }
        item {
            ResearchSectionTitle(if (isRussian) "МОЯ БИБЛИОТЕКА" else "MY LIBRARY", saved.size.toString())
        }
        if (saved.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = ResearchPanel), shape = RoundedCornerShape(16.dp)) {
                    Text(
                        if (isRussian) "Сохранённые публикации появятся здесь. Добавляйте их из результатов поиска."
                        else "Saved publications will appear here. Add them from your search results.",
                        color = ResearchMuted, fontSize = 12.sp, lineHeight = 18.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(saved, key = { "saved-${it.doi}" }) { source ->
                ResearchSourceCard(
                    source = source,
                    isRussian = isRussian,
                    actionLabel = if (isRussian) "Открыть DOI ↗" else "Open DOI ↗",
                    onAction = { runCatching { uriHandler.openUri(source.url) } },
                    onOpen = { runCatching { uriHandler.openUri(source.url) } }
                )
            }
        }
        item {
            Text(
                if (isRussian) "Проверка Crossref подтверждает наличие библиографической записи и DOI, но не подтверждает рецензирование или достоверность выводов публикации."
                else "Crossref verification confirms a bibliographic record and DOI, not peer-review status or the accuracy of a publication's findings.",
                color = ResearchMuted.copy(alpha = 0.8f), fontSize = 10.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
    }
}

@Composable
private fun ResearchSectionTitle(title: String, count: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, color = ResearchBright, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
        Text(count, color = ResearchMuted, fontSize = 11.sp)
    }
}

@Composable
private fun ResearchSourceCard(
    source: ResearchSourceDto,
    isRussian: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    onOpen: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ResearchPanel),
        shape = RoundedCornerShape(17.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ResearchStroke)
    ) {
        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(source.title, color = ResearchPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 19.sp)
            val authors = source.authors.joinToString(", ").ifBlank { if (isRussian) "Авторы не указаны" else "Authors not listed" }
            Text(authors, color = ResearchMuted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(source.year, source.containerTitle.ifBlank { source.publisher }).filter { it.isNotBlank() }.joinToString(" · "),
                color = ResearchMuted, fontSize = 11.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DOI", color = ResearchBright, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(source.doi, color = ResearchMuted, fontSize = 10.sp, modifier = Modifier.weight(1f).clickable { onOpen() })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(actionLabel, color = ResearchBright, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onAction() }.padding(vertical = 3.dp))
                Spacer(Modifier.weight(1f))
                Text(if (source.metadataVerified) "✓ ${source.verificationProvider}" else source.verificationProvider, color = ResearchMuted, fontSize = 10.sp)
            }
        }
    }
}
