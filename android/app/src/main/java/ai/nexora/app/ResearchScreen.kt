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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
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
    var libraryFilter by rememberSaveable { mutableStateOf("") }
    var collectionFilter by rememberSaveable { mutableStateOf("") }
    var sortByYear by rememberSaveable { mutableStateOf(true) }
    var collectionDraft by rememberSaveable { mutableStateOf("") }
    var importText by rememberSaveable { mutableStateOf("") }
    var isImporting by remember { mutableStateOf(false) }
    var exportPreview by remember { mutableStateOf("") }
    var selectedDois by remember { mutableStateOf<Set<String>>(emptySet()) }
    var mergeFromDraft by rememberSaveable { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val visibleSaved = remember(saved, libraryFilter, collectionFilter, sortByYear) {
        val textNeedle = libraryFilter.trim().lowercase()
        val collectionNeedle = collectionFilter.trim().lowercase()
        saved.filter { source ->
            (textNeedle.isBlank() || listOf(source.title, source.authors.joinToString(" "), source.year, source.containerTitle, source.publisher, source.collection, source.doi).any { it.lowercase().contains(textNeedle) }) &&
                (collectionNeedle.isBlank() || source.collection.lowercase().contains(collectionNeedle))
        }.sortedWith(
            if (sortByYear) compareByDescending<ResearchSourceDto> { it.year.toIntOrNull() ?: 0 }.thenBy { it.title.lowercase() }
            else compareBy<ResearchSourceDto> { it.title.lowercase() }
        )
    }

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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = libraryFilter,
                    onValueChange = { libraryFilter = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(if (isRussian) "Фильтр: автор, год, журнал, название, коллекция" else "Filter: author, year, journal, title, collection", color = ResearchMuted) },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = ResearchPrimary, unfocusedTextColor = ResearchPrimary, focusedBorderColor = ResearchAccent, unfocusedBorderColor = ResearchStroke, cursorColor = ResearchBright, focusedContainerColor = ResearchPanel, unfocusedContainerColor = ResearchPanel)
                )
                OutlinedTextField(
                    value = collectionFilter,
                    onValueChange = { collectionFilter = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(if (isRussian) "Показать коллекцию (часть названия)" else "Filter collection (partial name)", color = ResearchMuted) },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = ResearchPrimary, unfocusedTextColor = ResearchPrimary, focusedBorderColor = ResearchAccent, unfocusedBorderColor = ResearchStroke, cursorColor = ResearchBright, focusedContainerColor = ResearchPanel, unfocusedContainerColor = ResearchPanel)
                )
                Button(onClick = { sortByYear = !sortByYear }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ResearchPanel, contentColor = ResearchPrimary)) {
                    Text(if (sortByYear) (if (isRussian) "Сортировка: год ↓" else "Sort: year ↓") else (if (isRussian) "Сортировка: название А–Я" else "Sort: title A–Z"))
                }
                OutlinedTextField(
                    value = collectionDraft,
                    onValueChange = { collectionDraft = it.take(60) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(if (isRussian) "Коллекция для карточки (например, AI Education)" else "Collection for a card (e.g. AI Education)", color = ResearchMuted) },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = ResearchPrimary, unfocusedTextColor = ResearchPrimary, focusedBorderColor = ResearchAccent, unfocusedBorderColor = ResearchStroke, cursorColor = ResearchBright, focusedContainerColor = ResearchPanel, unfocusedContainerColor = ResearchPanel)
                )
                OutlinedTextField(
                    value = mergeFromDraft,
                    onValueChange = { mergeFromDraft = it.take(600) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(if (isRussian) "Объединить коллекции (через запятую)" else "Merge collections (comma-separated)", color = ResearchMuted) },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = ResearchPrimary, unfocusedTextColor = ResearchPrimary, focusedBorderColor = ResearchAccent, unfocusedBorderColor = ResearchStroke, cursorColor = ResearchBright, focusedContainerColor = ResearchPanel, unfocusedContainerColor = ResearchPanel)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(onClick = {
                        val names = mergeFromDraft.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
                        scope.launch {
                            runCatching { ResearchApi.mergeCollections(names, collectionDraft.trim()); saved = ResearchApi.saved() }
                                .onSuccess { message = if (isRussian) "Коллекции объединены." else "Collections merged." }
                                .onFailure { message = it.message ?: "Merge failed" }
                        }
                    }, enabled = mergeFromDraft.isNotBlank() && collectionDraft.isNotBlank(), modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = ResearchPanel, contentColor = ResearchPrimary)) {
                        Text(if (isRussian) "Объединить" else "Merge")
                    }
                    Button(onClick = {
                        scope.launch {
                            runCatching { ResearchApi.setCollectionBulk(selectedDois.toList(), collectionDraft.trim()); saved = ResearchApi.saved(); selectedDois = emptySet() }
                                .onSuccess { message = if (isRussian) "Выбранные публикации перемещены." else "Selected sources moved." }
                                .onFailure { message = it.message ?: "Bulk move failed" }
                        }
                    }, enabled = selectedDois.isNotEmpty() && collectionDraft.isNotBlank(), modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = ResearchAccent, contentColor = Color(0xFF21152F))) {
                        Text(if (isRussian) "Переместить (${selectedDois.size})" else "Move (${selectedDois.size})")
                    }
                }
                Button(onClick = {
                    scope.launch {
                        runCatching { ResearchApi.setCollectionBulk(selectedDois.toList(), ""); saved = ResearchApi.saved(); selectedDois = emptySet() }
                            .onSuccess { message = if (isRussian) "Коллекция снята с выбранных публикаций." else "Collection assignment cleared from selected sources." }
                            .onFailure { message = it.message ?: "Clear collection failed" }
                    }
                }, enabled = selectedDois.isNotEmpty(), modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ResearchPanel, contentColor = ResearchPrimary)) {
                    Text(if (isRussian) "Очистить коллекцию у выбранных" else "Clear collection from selected")
                }
                Button(onClick = { confirmDelete = true }, enabled = selectedDois.isNotEmpty(), modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ResearchPanel, contentColor = ResearchPrimary)) {
                    Text(if (isRussian) "Удалить выбранные (${selectedDois.size})" else "Delete selected (${selectedDois.size})")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { selectedDois = visibleSaved.take(100).map { it.doi }.toSet() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = ResearchPanel, contentColor = ResearchPrimary)) { Text(if (isRussian) "Выбрать видимые" else "Select visible") }
                    Button(onClick = { selectedDois = emptySet() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = ResearchPanel, contentColor = ResearchPrimary)) { Text(if (isRussian) "Снять выбор" else "Clear selection") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val filtered = saved.filter { source ->
                            val needle = libraryFilter.trim().lowercase()
                            needle.isBlank() || listOf(source.title, source.authors.joinToString(" "), source.year, source.containerTitle, source.publisher, source.collection, source.doi).any { it.lowercase().contains(needle) }
                        }
                        val bib = filtered.joinToString("\n\n") { source ->
                            val key = source.doi.substringAfterLast('/').replace(Regex("[^A-Za-z0-9]"), "").take(24).ifBlank { "source" }
                            val authors = source.authors.joinToString(" and ")
                            "@article{$key,\n  author = {$authors},\n  title = {${source.title}},\n  journal = {${source.containerTitle}},\n  year = {${source.year}},\n  doi = {${source.doi}}\n}"
                        }
                        clipboard.setText(AnnotatedString(bib))
                        exportPreview = bib
                        message = if (isRussian) "BibTeX скопирован (${filtered.size})." else "BibTeX copied (${filtered.size})."
                    }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = ResearchAccent, contentColor = Color(0xFF21152F))) { Text("BibTeX") }
                    Button(onClick = {
                        val filtered = saved.filter { source ->
                            val needle = libraryFilter.trim().lowercase()
                            needle.isBlank() || listOf(source.title, source.authors.joinToString(" "), source.year, source.containerTitle, source.publisher, source.collection, source.doi).any { it.lowercase().contains(needle) }
                        }
                        val ris = filtered.joinToString("\n\n") { source ->
                            buildString {
                                append("TY  - JOUR\n")
                                source.authors.forEach { append("AU  - $it\n") }
                                append("TI  - ${source.title}\n")
                                if (source.containerTitle.isNotBlank()) append("JO  - ${source.containerTitle}\n")
                                if (source.year.isNotBlank()) append("PY  - ${source.year}\n")
                                append("DO  - ${source.doi}\nUR  - ${source.url}\nER  -")
                            }
                        }
                        clipboard.setText(AnnotatedString(ris))
                        exportPreview = ris
                        message = if (isRussian) "RIS скопирован (${filtered.size})." else "RIS copied (${filtered.size})."
                    }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = ResearchPanel, contentColor = ResearchPrimary)) { Text("RIS") }
                }
                OutlinedTextField(
                    value = importText,
                    onValueChange = { importText = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 5,
                    placeholder = { Text(if (isRussian) "Вставьте BibTeX или RIS. DOI повторно проверяются в Crossref." else "Paste BibTeX or RIS. DOI records are re-verified through Crossref.", color = ResearchMuted) },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = ResearchPrimary, unfocusedTextColor = ResearchPrimary, focusedBorderColor = ResearchAccent, unfocusedBorderColor = ResearchStroke, cursorColor = ResearchBright, focusedContainerColor = ResearchPanel, unfocusedContainerColor = ResearchPanel)
                )
                Button(
                    onClick = {
                        val dois = Regex("(?i)(?:doi\\s*=\\s*\\{?|DO\\s+-\\s*|https?://(?:dx\\.)?doi\\.org/)(10\\.\\d{4,9}/[^\\s,};]+)")
                            .findAll(importText).map { it.groupValues[1].trimEnd('.', ')') }.distinct().take(50).toList()
                        if (dois.isEmpty()) {
                            message = if (isRussian) "В импортируемом тексте не найдены DOI." else "No DOI identifiers found in the import text."
                        } else {
                            scope.launch {
                                isImporting = true
                                var imported = 0
                                dois.forEach { doi ->
                                    runCatching { ResearchApi.save(doi) }.onSuccess { source ->
                                        saved = (saved.filterNot { it.doi == source.doi } + source)
                                        imported++
                                    }
                                }
                                message = if (isRussian) "Проверено и добавлено: $imported из ${dois.size}. Остальные DOI не удалось подтвердить в Crossref." else "Verified and added: $imported of ${dois.size}. Remaining DOI records could not be confirmed by Crossref."
                                importText = ""
                                isImporting = false
                            }
                        }
                    },
                    enabled = importText.isNotBlank() && !isImporting,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = ResearchPanel, contentColor = ResearchPrimary)
                ) { Text(if (isImporting) (if (isRussian) "Импорт…" else "Importing…") else (if (isRussian) "Импортировать BibTeX / RIS" else "Import BibTeX / RIS")) }
                if (exportPreview.isNotBlank()) Text(if (isRussian) "Последний экспорт скопирован в буфер обмена." else "Latest export copied to clipboard.", color = ResearchMuted, fontSize = 10.sp)
                if (message.isNotBlank()) Text(message, color = ResearchBright, fontSize = 11.sp)
            }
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
            visibleSaved.groupBy { it.collection.ifBlank { if (isRussian) "Без коллекции" else "Unassigned" } }
                .toSortedMap()
                .forEach { (collectionName, sourcesInCollection) ->
                    item(key = "saved-group-$collectionName") {
                        ResearchSectionTitle(collectionName.uppercase(), sourcesInCollection.size.toString())
                    }
                    items(sourcesInCollection, key = { "saved-${it.doi}" }) { source ->
                        ResearchSourceCard(
                            source = source,
                            isRussian = isRussian,
                            actionLabel = if (collectionDraft.isBlank()) (if (isRussian) "Открыть DOI ↗" else "Open DOI ↗") else (if (isRussian) "В коллекцию: $collectionDraft" else "Add to: $collectionDraft"),
                            onAction = {
                                if (collectionDraft.isBlank()) runCatching { uriHandler.openUri(source.url) }
                                else scope.launch {
                                    runCatching { ResearchApi.setCollection(source.doi, collectionDraft.trim()); saved = ResearchApi.saved() }
                                        .onSuccess { message = if (isRussian) "Коллекция обновлена." else "Collection updated." }
                                        .onFailure { message = it.message ?: "Collection update failed" }
                                }
                            },
                            onOpen = { runCatching { uriHandler.openUri(source.url) } },
                            isSelected = source.doi in selectedDois,
                            onSelect = {
                                if (source.doi in selectedDois) selectedDois = selectedDois - source.doi
                                else if (selectedDois.size < 100) selectedDois = selectedDois + source.doi
                                else message = if (isRussian) "За одну операцию можно выбрать не более 100 публикаций." else "Select up to 100 sources per operation."
                            }
                        )
                    }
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
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (isRussian) "Удалить публикации?" else "Delete publications?") },
            text = { Text(if (isRussian) "Будет удалено выбранных записей: ${selectedDois.size}. Это действие нельзя отменить." else "The selected ${selectedDois.size} records will be removed. This cannot be undone.") },
            confirmButton = {
                Button(onClick = {
                    confirmDelete = false
                    scope.launch {
                        runCatching { ResearchApi.deleteSources(selectedDois.toList()); saved = ResearchApi.saved(); selectedDois = emptySet() }
                            .onSuccess { message = if (isRussian) "Выбранные публикации удалены." else "Selected sources deleted." }
                            .onFailure { message = it.message ?: "Delete failed" }
                    }
                }) { Text(if (isRussian) "Удалить" else "Delete") }
            },
            dismissButton = {
                Button(onClick = { confirmDelete = false }) { Text(if (isRussian) "Отмена" else "Cancel") }
            }
        )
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
    onOpen: () -> Unit,
    isSelected: Boolean = false,
    onSelect: () -> Unit = {}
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
            if (source.collection.isNotBlank()) Text("• ${source.collection}", color = ResearchBright, fontSize = 9.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (isSelected) (if (isRussian) "✓ Выбрано" else "✓ Selected") else (if (isRussian) "Выбрать" else "Select"), color = ResearchBright, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onSelect() }.padding(vertical = 3.dp))
                Text(actionLabel, color = ResearchBright, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onAction() }.padding(vertical = 3.dp))
                Spacer(Modifier.weight(1f))
                Text(if (source.metadataVerified) "✓ ${source.verificationProvider}" else source.verificationProvider, color = ResearchMuted, fontSize = 10.sp)
            }
        }
    }
}
