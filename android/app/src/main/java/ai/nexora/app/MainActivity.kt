package ai.nexora.app

import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Canvas = Color(0xFF0D0B13)
private val Panel = Color(0xFF171320)
private val PanelRaised = Color(0xFF211A2D)
private val Accent = Color(0xFFB58AFF)
private val AccentBright = Color(0xFFD1B5FF)
private val TextPrimary = Color(0xFFF7F2FF)
private val TextMuted = Color(0xFFAAA1B8)
private val Stroke = Color(0xFF393047)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NexoraApp() }
    }
}

@Composable
private fun NexoraApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf(SessionStore.load(context)) }
    LaunchedEffect(session?.accessToken) {
        ProjectApi.setAccessToken(session?.accessToken)
    }
    var isRussian by rememberSaveable {
        mutableStateOf(Locale.getDefault().language.lowercase() !in listOf("en"))
    }
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    var creatingProject by rememberSaveable { mutableStateOf(false) }

    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = Canvas) {
            if (session == null) {
                AuthScreen(
                    isRussian = isRussian,
                    onLanguage = { isRussian = !isRussian },
                    onAuthenticated = { authenticated ->
                        val stored = StoredSession(
                            accessToken = authenticated.accessToken,
                            userId = authenticated.userId,
                            email = authenticated.email
                        )
                        SessionStore.save(context, stored)
                        ProjectApi.setAccessToken(stored.accessToken)
                        session = stored
                    }
                )
            } else {
                Scaffold(
                    containerColor = Canvas,
                    bottomBar = {
                        if (!creatingProject) {
                            BottomNavigation(
                                selected = selectedTab,
                                isRussian = isRussian,
                                onSelect = { selectedTab = it }
                            )
                        }
                    }
                ) { padding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color(0xFF21152F), Canvas, Canvas),
                                    endY = 1000f
                                )
                            )
                            .padding(padding)
                    ) {
                        if (creatingProject) {
                            CreateProjectScreen(
                                isRussian = isRussian,
                                onBack = { creatingProject = false }
                            )
                        } else {
                            when (selectedTab) {
                                0 -> HomeScreen(
                                    isRussian = isRussian,
                                    onCreate = { creatingProject = true },
                                    onLanguage = { isRussian = !isRussian }
                                )
                                1 -> ProjectsScreen(isRussian, onCreate = { creatingProject = true })
                                2 -> TemplatesScreen(isRussian) { creatingProject = true }
                                else -> ProfileScreen(
                                    isRussian = isRussian,
                                    userEmail = session!!.email,
                                    onLanguage = { isRussian = !isRussian },
                                    onLogout = {
                                        scope.launch {
                                            runCatching { ProjectApi.logout() }
                                            SessionStore.clear(context)
                                            ProjectApi.setAccessToken(null)
                                            session = null
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomNavigation(
    selected: Int,
    isRussian: Boolean,
    onSelect: (Int) -> Unit
) {
    val labels = if (isRussian) listOf("Главная", "Проекты", "Шаблоны", "Профиль")
        else listOf("Home", "Projects", "Templates", "Profile")
    val symbols = listOf("⌂", "▤", "✧", "◉")
    Surface(color = Color(0xF516121E), shadowElevation = 18.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(width = 1.dp, color = Stroke.copy(alpha = 0.55f))
                .padding(horizontal = 8.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            labels.forEachIndexed { index, label ->
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelect(index) }
                        .padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = symbols[index],
                        color = if (selected == index) AccentBright else TextMuted,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = label,
                        color = if (selected == index) TextPrimary else TextMuted,
                        fontSize = 10.sp,
                        fontWeight = if (selected == index) FontWeight.SemiBold else FontWeight.Normal
                    )
                    if (selected == index) {
                        Box(
                            Modifier
                                .padding(top = 1.dp)
                                .size(width = 16.dp, height = 3.dp)
                                .background(Accent, CircleShape)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    isRussian: Boolean,
    onCreate: () -> Unit,
    onLanguage: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp, end = 20.dp, top = 18.dp, bottom = 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("NEXORA", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                    Text("AI OFFICE", color = AccentBright, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                }
                Text(
                    text = if (isRussian) "RU  ·  EN" else "EN  ·  RU",
                    color = TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .border(1.dp, Stroke, RoundedCornerShape(50))
                        .clickable { onLanguage() }
                        .padding(horizontal = 13.dp, vertical = 9.dp)
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .background(PanelRaised, CircleShape)
                        .border(1.dp, Stroke, CircleShape),
                    contentAlignment = Alignment.Center
                ) { Text("✦", color = AccentBright, fontSize = 18.sp) }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (isRussian) "От идеи — к готовому документу." else "From an idea to a finished document.",
                    color = TextPrimary,
                    fontSize = 29.sp,
                    lineHeight = 35.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (isRussian) "Опишите задачу. NEXORA поможет собрать исследование, материалы и редактируемые файлы в одном проекте."
                    else "Describe the task. NEXORA helps bring research, content and editable files together in one project.",
                    color = TextMuted,
                    fontSize = 14.sp,
                    lineHeight = 21.sp
                )
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = PanelRaised),
                border = androidx.compose.foundation.BorderStroke(1.dp, Accent.copy(alpha = 0.38f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(listOf(Color(0xFF332344), Color(0xFF20182C), Color(0xFF191522)))
                        )
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (isRussian) "✦  AI WORKSPACE" else "✦  AI WORKSPACE", color = AccentBright, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                        Spacer(Modifier.weight(1f))
                        Text(if (isRussian) "НОВЫЙ ПРОЕКТ" else "NEW PROJECT", color = TextMuted, fontSize = 9.sp, letterSpacing = 1.sp)
                    }
                    Text(
                        if (isRussian) "Что создадим сегодня?" else "What are we creating today?",
                        color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold
                    )
                    Text(
                        if (isRussian) "Документ, презентацию, таблицу или целый комплект материалов."
                        else "A document, presentation, spreadsheet or a complete project bundle.",
                        color = TextMuted, fontSize = 13.sp, lineHeight = 19.sp
                    )
                    Button(
                        onClick = onCreate,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(15.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF21152F))
                    ) {
                        Text(if (isRussian) "＋  Создать проект" else "＋  Create a project", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item { SectionTitle(if (isRussian) "Инструменты AI Office" else "AI Office tools", if (isRussian) "Рабочие форматы" else "Create in your format") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToolCard("▤", "DOCX", if (isRussian) "Документы" else "Documents", Modifier.weight(1f))
                    ToolCard("▧", "PPTX", if (isRussian) "Презентации" else "Presentations", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToolCard("▦", "XLSX", if (isRussian) "Таблицы" else "Spreadsheets", Modifier.weight(1f))
                    ToolCard("◫", "PDF + ZIP", if (isRussian) "Экспорт и наборы" else "Export & bundles", Modifier.weight(1f))
                }
            }
        }
        item { SectionTitle(if (isRussian) "Недавние проекты" else "Recent projects", if (isRussian) "Ваше рабочее пространство" else "Your workspace") }
        item {
            EmptyState(
                title = if (isRussian) "Пока здесь пусто" else "Nothing here yet",
                body = if (isRussian) "Созданные документы и проекты будут отображаться в этом разделе."
                    else "Your generated documents and projects will appear here.",
                action = if (isRussian) "Создать первый проект" else "Create your first project",
                onClick = onCreate
            )
        }
        item {
            Text(
                if (isRussian) "NEXORA AI · Рабочая среда для идей и документов"
                else "NEXORA AI · A workspace for ideas and documents",
                color = TextMuted.copy(alpha = 0.65f),
                fontSize = 10.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun ToolCard(symbol: String, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Panel),
        border = androidx.compose.foundation.BorderStroke(1.dp, Stroke.copy(alpha = 0.8f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(symbol, color = AccentBright, fontSize = 22.sp)
            Text(title, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SectionTitle(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = TextMuted, fontSize = 11.sp)
    }
}

@Composable
private fun EmptyState(title: String, body: String, action: String, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Panel),
        border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text("✧", color = Accent, fontSize = 24.sp)
            Text(title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(body, color = TextMuted, fontSize = 12.sp, lineHeight = 18.sp)
            Text(action + "  →", color = AccentBright, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onClick() }.padding(top = 3.dp))
        }
    }
}

@Composable
private fun CreateProjectScreen(isRussian: Boolean, onBack: () -> Unit) {
    var prompt by rememberSaveable { mutableStateOf("") }
    var projectName by rememberSaveable { mutableStateOf("") }
    var requestStatus by rememberSaveable { mutableStateOf("") }
    var jobId by rememberSaveable { mutableStateOf("") }
    var jobStatus by rememberSaveable { mutableStateOf("") }
    var isSubmitting by rememberSaveable { mutableStateOf(false) }
    var artifacts by remember { mutableStateOf(emptyList<ArtifactDto>()) }
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val formats = remember { mutableStateListOf("DOCX") }
    val choices = listOf("DOCX", "PPTX", "XLSX", "PDF", "ZIP")

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("‹", color = AccentBright, fontSize = 32.sp, modifier = Modifier.clickable { onBack() }.padding(end = 12.dp))
                Column {
                    Text(if (isRussian) "Новый проект" else "New project", color = TextPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Text(if (isRussian) "Опишите результат, который хотите получить" else "Describe the result you want to create", color = TextMuted, fontSize = 12.sp)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldLabel(if (isRussian) "НАЗВАНИЕ ПРОЕКТА" else "PROJECT NAME")
                OutlinedTextField(
                    value = projectName,
                    onValueChange = { projectName = it; requestStatus = ""; jobId = "" },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(if (isRussian) "Например, Маркетинговая стратегия" else "e.g. Marketing strategy", color = TextMuted) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors()
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldLabel(if (isRussian) "ОПИШИТЕ ЗАДАЧУ" else "DESCRIBE YOUR TASK")
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it; requestStatus = ""; jobId = "" },
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                    placeholder = {
                        Text(
                            if (isRussian) "Что нужно подготовить? Укажите тему, цель, аудиторию, желаемую структуру и важные требования..."
                            else "What should be prepared? Add the topic, goal, audience, desired structure and important requirements...",
                            color = TextMuted,
                            lineHeight = 19.sp
                        )
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = fieldColors()
                )
                Text(
                    if (isRussian) "Чем точнее описание, тем полезнее будет план проекта."
                    else "A clearer brief helps create a more useful project plan.",
                    color = TextMuted, fontSize = 11.sp
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FieldLabel(if (isRussian) "ФОРМАТЫ РЕЗУЛЬТАТА" else "OUTPUT FORMATS")
                Text(if (isRussian) "Можно выбрать несколько форматов." else "You can select more than one format.", color = TextMuted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    choices.take(3).forEach { format ->
                        FormatOption(format, format in formats) {
                            if (format in formats) formats.remove(format) else formats.add(format)
                            requestStatus = ""
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    choices.drop(3).forEach { format ->
                        FormatOption(format, format in formats) {
                            if (format in formats) formats.remove(format) else formats.add(format)
                            requestStatus = ""
                        }
                    }
                }
            }
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(16.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)
            ) {
                Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (isRussian) "✦  Что произойдёт дальше" else "✦  What happens next", color = AccentBright, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (isRussian) "Задача проходит через AI, создаёт редактируемые файлы и сохраняет их в хранилище. Ссылки появятся после завершения генерации."
                        else "Your brief is processed by AI, converted into editable files and stored securely. Download links appear when generation completes.",
                        color = TextMuted, fontSize = 12.sp, lineHeight = 18.sp
                    )
                }
            }
        }
        item {
            Button(
                onClick = {
                    scope.launch {
                        isSubmitting = true
                        requestStatus = ""
                        try {
                            val job = ProjectApi.createProject(
                                projectName.ifBlank { if (isRussian) "Новый проект" else "New project" },
                                prompt,
                                formats.toList()
                            )
                            jobId = job.id
                            jobStatus = job.status
                            requestStatus = job.message
                            artifacts = job.artifacts
                        } catch (error: Exception) {
                            requestStatus = error.message ?: if (isRussian) "Не удалось связаться с сервером" else "Could not reach the server"
                        } finally {
                            isSubmitting = false
                        }
                    }
                },
                enabled = prompt.trim().length >= 10 && formats.isNotEmpty() && !isSubmitting,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Accent,
                    contentColor = Color(0xFF21152F),
                    disabledContainerColor = PanelRaised,
                    disabledContentColor = TextMuted
                )
            ) {
                Text(
                    if (isSubmitting) {
                        if (isRussian) "Отправка..." else "Submitting..."
                    } else {
                        if (isRussian) "Отправить задачу в NEXORA  →" else "Send task to NEXORA  →"
                    },
                    fontWeight = FontWeight.Bold
                )
            }
        }
        if (requestStatus.isNotBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Panel),
                    shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Accent.copy(alpha = 0.45f))
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            if (jobId.isNotBlank()) (if (isRussian) "Задача принята сервером" else "Request accepted by API")
                            else (if (isRussian) "Ответ сервера" else "Server response"),
                            color = AccentBright, fontWeight = FontWeight.Bold, fontSize = 13.sp
                        )
                        Text(requestStatus, color = TextMuted, fontSize = 11.sp, lineHeight = 17.sp)
                        if (jobId.isNotBlank()) {
                            Text(
                                (if (isRussian) "Статус: " else "Status: ") + jobStatus,
                                color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                (if (isRussian) "ID проекта: " else "Project ID: ") + jobId,
                                color = TextMuted, fontSize = 10.sp
                            )
                            artifacts.forEachIndexed { index, artifact ->
                                Text(
                                    "↓  ${artifact.name}",
                                    color = AccentBright,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable {
                                        scope.launch {
                                            try {
                                                val url = ProjectApi.getArtifactDownloadUrl(jobId, index)
                                                uriHandler.openUri(url)
                                            } catch (error: Exception) {
                                                requestStatus = error.message ?: if (isRussian) "Не удалось получить файл." else "Could not retrieve the file."
                                            }
                                        }
                                    }.padding(vertical = 4.dp)
                                )
                            }
                            Text(
                                if (isRussian) "Обновить статус" else "Refresh status",
                                color = AccentBright, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable {
                                    scope.launch {
                                        try {
                                            val latest = ProjectApi.getProject(jobId)
                                            jobStatus = latest.status
                                            requestStatus = latest.message
                                            artifacts = latest.artifacts
                                        } catch (error: Exception) {
                                            requestStatus = error.message ?: "API request failed"
                                        }
                                    }
                                }.padding(vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldLabel(value: String) {
    Text(value, color = AccentBright, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
}

@Composable
private fun FormatOption(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontWeight = FontWeight.SemiBold, fontSize = 12.sp) },
        shape = RoundedCornerShape(12.dp),
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
            selectedContainerColor = Color(0xFF3B2B50),
            selectedLabelColor = AccentBright,
            labelColor = TextMuted
        ),
        border = androidx.compose.material3.FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = Stroke,
            selectedBorderColor = Accent
        )
    )
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    focusedBorderColor = Accent,
    unfocusedBorderColor = Stroke,
    focusedLabelColor = AccentBright,
    unfocusedLabelColor = TextMuted,
    cursorColor = AccentBright,
    focusedContainerColor = Panel,
    unfocusedContainerColor = Panel
)

@Composable
private fun ProjectsScreen(isRussian: Boolean, onCreate: () -> Unit) {
    var projects by remember { mutableStateOf<List<ProjectJobDto>>(emptyList()) }
    var selectedProject by remember { mutableStateOf<ProjectJobDto?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isDetailLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    var detailError by remember { mutableStateOf("") }
    var downloadMessage by remember { mutableStateOf("") }
    var previewFile by remember { mutableStateOf<java.io.File?>(null) }
    var previewTitle by remember { mutableStateOf("") }
    var officePreviewOpen by remember { mutableStateOf(false) }
    var officePreviewContent by remember { mutableStateOf<String?>(null) }
    var officePreviewTitle by remember { mutableStateOf("") }
    var officePreviewIsBinary by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var versions by remember { mutableStateOf<List<ProjectVersionDto>>(emptyList()) }
    var revisionBrief by remember { mutableStateOf("") }
    var isCreatingVersion by remember { mutableStateOf(false) }
    var versionMessage by remember { mutableStateOf("") }
    var compareVersion by remember { mutableStateOf<ProjectJobDto?>(null) }
    var isEditingContent by remember { mutableStateOf(false) }
    var isSavingEdits by remember { mutableStateOf(false) }
    var editTitle by remember { mutableStateOf("") }
    var editSummary by remember { mutableStateOf("") }
    var editBody by remember { mutableStateOf("") }
    var editTables by remember { mutableStateOf("") }
    var editSlides by remember { mutableStateOf("") }
    var editSheets by remember { mutableStateOf("") }
    var editBold by remember { mutableStateOf(false) }
    var editItalic by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current

    val loadProjects: suspend () -> Unit = {
        isLoading = true
        errorMessage = ""
        try { projects = ProjectApi.listProjects() }
        catch (error: Exception) { errorMessage = error.message ?: if (isRussian) "Не удалось загрузить проекты." else "Could not load projects." }
        finally { isLoading = false }
    }
    LaunchedEffect(Unit) { loadProjects() }

    val openProject: (ProjectJobDto) -> Unit = { project ->
        selectedProject = project
        isDetailLoading = true
        detailError = ""
        downloadMessage = ""
        isEditingContent = false
        scope.launch {
            try {
                val loaded = ProjectApi.getProject(project.id)
                selectedProject = loaded
                versions = ProjectApi.listVersions(loaded.rootProjectId)
                editTitle = loaded.preview?.title.orEmpty()
                editSummary = loaded.preview?.summary.orEmpty()
                editBody = loaded.preview?.sections?.joinToString("\n\n") { section ->
                    (if (section.heading.isNotBlank()) section.heading + "\n" else "") + section.body.joinToString("\n\n")
                }.orEmpty()
                val source = loaded.contentJson?.let { runCatching { JSONObject(it) }.getOrNull() }
                editTables = source?.optJSONArray("tables")?.let { array ->
                    (0 until array.length()).joinToString("\n\n") { index ->
                        val table = array.optJSONObject(index) ?: JSONObject()
                        val headers = table.optJSONArray("headers") ?: JSONArray()
                        val rows = table.optJSONArray("rows") ?: JSONArray()
                        buildString {
                            append(table.optString("name", "Table")).append("\n")
                            append((0 until headers.length()).joinToString("\t") { headers.optString(it) })
                            for (rowIndex in 0 until rows.length()) {
                                val row = rows.optJSONArray(rowIndex) ?: JSONArray()
                                append("\n").append((0 until row.length()).joinToString("\t") { row.optString(it) })
                            }
                        }
                    }
                }.orEmpty()
                editSlides = source?.optJSONArray("slides")?.let { array ->
                    (0 until array.length()).joinToString("\n\n") { index ->
                        val slide = array.optJSONObject(index) ?: JSONObject()
                        val bullets = slide.optJSONArray("bullets") ?: JSONArray()
                        buildString {
                            append(slide.optString("title")).append("\n")
                            for (bulletIndex in 0 until bullets.length()) append("- ").append(bullets.optString(bulletIndex)).append("\n")
                        }.trimEnd()
                    }
                }.orEmpty()
                editSheets = source?.optJSONArray("sheets")?.let { array ->
                    (0 until array.length()).joinToString("\n\n") { index ->
                        val sheet = array.optJSONObject(index) ?: JSONObject()
                        val rows = sheet.optJSONArray("rows") ?: JSONArray()
                        buildString {
                            append("Sheet: ").append(sheet.optString("name", "Data")).append("\n")
                            for (rowIndex in 0 until rows.length()) {
                                val row = rows.optJSONArray(rowIndex) ?: JSONArray()
                                append((0 until row.length()).joinToString("\t") { row.optString(it) }).append("\n")
                            }
                        }.trimEnd()
                    }
                }.orEmpty()
                val style = source?.optJSONObject("style")
                editBold = style?.optBoolean("bold", false) ?: false
                editItalic = style?.optBoolean("italic", false) ?: false
            } catch (error: Exception) { detailError = error.message ?: if (isRussian) "Не удалось обновить проект." else "Could not refresh project." }
            finally { isDetailLoading = false }
        }
    }

    val project = selectedProject
    if (project != null) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text(if (isRussian) "←  Все проекты" else "←  All projects", color = AccentBright, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { selectedProject = null }.padding(vertical = 6.dp))
                Text(project.name, color = TextPrimary, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text((if (isRussian) "Статус: " else "Status: ") + project.status, color = AccentBright, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (project.createdAt.isNotBlank()) Text(project.createdAt.replace("T", " ").substringBefore("."), color = TextMuted, fontSize = 10.sp)
            }
            if (isDetailLoading) item { Text(if (isRussian) "Обновляем данные проекта..." else "Refreshing project details...", color = TextMuted, fontSize = 12.sp) }
            if (detailError.isNotBlank()) item { Text(detailError, color = AccentBright, fontSize = 12.sp) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)) {
                    Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(if (isRussian) "Описание задачи" else "Project brief", color = AccentBright, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(project.description.ifBlank { if (isRussian) "Описание не указано." else "No description provided." }, color = TextPrimary, fontSize = 13.sp, lineHeight = 19.sp)
                        if (project.formats.isNotEmpty()) Text((if (isRussian) "Форматы: " else "Formats: ") + project.formats.joinToString(" · "), color = TextMuted, fontSize = 11.sp)
                        if (project.message.isNotBlank()) Text(project.message, color = TextMuted, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Accent.copy(alpha = 0.4f))) {
                    Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(if (isRussian) "Версии проекта" else "Project versions", color = AccentBright, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(if (isRussian) "Каждая генерация сохраняется отдельно. Предыдущие версии можно сравнить и восстановить." else "Each generation is saved separately. You can compare and restore previous versions.", color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
                        Text((if (isRussian) "Открыта версия " else "Viewing version ") + "v${project.versionNumber}", color = TextPrimary, fontSize = 12.sp)
                        if (versions.isEmpty()) Text(if (isRussian) "Загружаем историю версий..." else "Loading version history...", color = TextMuted, fontSize = 11.sp)
                        versions.forEach { version ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("v${version.versionNumber}  ·  ${version.status}", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        Text(version.createdAt.replace("T", " ").substringBefore("."), color = TextMuted, fontSize = 9.sp)
                                    }
                                    if (version.isCurrent) Text(if (isRussian) "Текущая" else "Current", color = AccentBright, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                                if (version.status == "completed" && version.id != project.id) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                        Text(if (isRussian) "Сравнить" else "Compare", color = AccentBright, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable {
                                            scope.launch {
                                                try { compareVersion = ProjectApi.getProject(version.id) }
                                                catch (error: Exception) { versionMessage = error.message ?: if (isRussian) "Не удалось загрузить версию." else "Could not load version." }
                                            }
                                        }.padding(vertical = 3.dp))
                                        Text(if (isRussian) "Восстановить" else "Restore", color = AccentBright, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable {
                                            scope.launch {
                                                try {
                                                    ProjectApi.activateVersion(project.rootProjectId, version.id)
                                                    selectedProject = ProjectApi.getProject(version.id)
                                                    versions = ProjectApi.listVersions(project.rootProjectId)
                                                    compareVersion = null
                                                    versionMessage = if (isRussian) "Выбранная версия восстановлена." else "Selected version is now active."
                                                } catch (error: Exception) { versionMessage = error.message ?: if (isRussian) "Не удалось восстановить версию." else "Could not restore version." }
                                            }
                                        }.padding(vertical = 3.dp))
                                    }
                                }
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Stroke))
                        Text(if (isRussian) "Создать новую версию" else "Create a new version", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = revisionBrief,
                            onValueChange = { revisionBrief = it },
                            modifier = Modifier.fillMaxWidth().height(130.dp),
                            placeholder = { Text(if (isRussian) "Опишите, что нужно изменить..." else "Describe what should change...", color = TextMuted) },
                            shape = RoundedCornerShape(13.dp),
                            colors = fieldColors()
                        )
                        Text(if (isRussian) "Форматы: " + project.formats.joinToString(" · ") else "Formats: " + project.formats.joinToString(" · "), color = TextMuted, fontSize = 10.sp)
                        Button(
                            onClick = {
                                scope.launch {
                                    isCreatingVersion = true
                                    versionMessage = ""
                                    try {
                                        val next = ProjectApi.createVersion(project.rootProjectId, revisionBrief, project.formats)
                                        selectedProject = next
                                        versions = ProjectApi.listVersions(project.rootProjectId)
                                        compareVersion = null
                                        versionMessage = if (isRussian) "Версия v${next.versionNumber} поставлена в очередь." else "Version v${next.versionNumber} has been queued."
                                    } catch (error: Exception) { versionMessage = error.message ?: if (isRussian) "Не удалось создать версию." else "Could not create version." }
                                    finally { isCreatingVersion = false }
                                }
                            },
                            enabled = revisionBrief.trim().length >= 10 && !isCreatingVersion,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF21152F))
                        ) { Text(if (isCreatingVersion) { if (isRussian) "Создаём..." else "Creating..." } else { if (isRussian) "Создать версию  →" else "Create version  →" }, fontWeight = FontWeight.Bold) }
                        if (versionMessage.isNotBlank()) Text(versionMessage, color = AccentBright, fontSize = 11.sp)
                    }
                }
            }
            if (compareVersion != null) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Accent.copy(alpha = 0.4f))) {
                        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (isRussian) "Сравнение версий" else "Version comparison", color = AccentBright, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(if (isRussian) "Текущая · v${project.versionNumber}" else "Current · v${project.versionNumber}", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(project.preview?.summary ?: project.description, color = TextMuted, fontSize = 11.sp, lineHeight = 16.sp)
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Stroke))
                            Text(if (isRussian) "Сравниваемая · v${compareVersion!!.versionNumber}" else "Compared · v${compareVersion!!.versionNumber}", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(compareVersion!!.preview?.summary ?: compareVersion!!.description, color = TextMuted, fontSize = 11.sp, lineHeight = 16.sp)
                            Text(if (isRussian) "Закрыть сравнение" else "Close comparison", color = AccentBright, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { compareVersion = null }.padding(vertical = 4.dp))
                        }
                    }
                }
            }
            if (project.preview != null && project.contentJson != null && project.status == "completed") {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Accent.copy(alpha = 0.55f))) {
                        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(if (isRussian) "Редактор документа" else "Document editor", color = AccentBright, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(if (isRussian) "Изменения сохраняются как новая версия. Исходные файлы останутся без изменений." else "Edits are saved as a new version. Original files remain unchanged.", color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
                            if (!isEditingContent) {
                                Button(onClick = {
                                    val source = project.contentJson?.let { runCatching { JSONObject(it) }.getOrNull() }
                                    editTitle = source?.optString("title").orEmpty().ifBlank { project.preview.title }
                                    editSummary = source?.optString("summary").orEmpty().ifBlank { project.preview.summary }
                                    editBody = source?.optJSONArray("sections")?.let { sections ->
                                        (0 until sections.length()).joinToString("\n\n") { index ->
                                            val section = sections.optJSONObject(index) ?: JSONObject()
                                            val heading = section.optString("heading")
                                            val body = section.optJSONArray("body") ?: JSONArray()
                                            (if (heading.isNotBlank()) heading + "\n" else "") + (0 until body.length()).joinToString("\n\n") { body.optString(it) }
                                        }
                                    }.orEmpty().ifBlank { project.preview.sections.joinToString("\n\n") { section -> (if (section.heading.isNotBlank()) section.heading + "\n" else "") + section.body.joinToString("\n\n") } }
                                    editTables = source?.optJSONArray("tables")?.let { array ->
                                        (0 until array.length()).joinToString("\n\n") { index ->
                                            val table = array.optJSONObject(index) ?: JSONObject()
                                            val headers = table.optJSONArray("headers") ?: JSONArray()
                                            val rows = table.optJSONArray("rows") ?: JSONArray()
                                            buildString {
                                                append(table.optString("name", "Table")).append("\n")
                                                append((0 until headers.length()).joinToString("\t") { headers.optString(it) })
                                                for (rowIndex in 0 until rows.length()) {
                                                    val row = rows.optJSONArray(rowIndex) ?: JSONArray()
                                                    append("\n").append((0 until row.length()).joinToString("\t") { row.optString(it) })
                                                }
                                            }
                                        }
                                    }.orEmpty()
                                    editSlides = source?.optJSONArray("slides")?.let { array ->
                                        (0 until array.length()).joinToString("\n\n") { index ->
                                            val slide = array.optJSONObject(index) ?: JSONObject()
                                            val bullets = slide.optJSONArray("bullets") ?: JSONArray()
                                            buildString {
                                                append(slide.optString("title")).append("\n")
                                                for (bulletIndex in 0 until bullets.length()) append("- ").append(bullets.optString(bulletIndex)).append("\n")
                                            }.trimEnd()
                                        }
                                    }.orEmpty()
                                    editSheets = source?.optJSONArray("sheets")?.let { array ->
                                        (0 until array.length()).joinToString("\n\n") { index ->
                                            val sheet = array.optJSONObject(index) ?: JSONObject()
                                            val rows = sheet.optJSONArray("rows") ?: JSONArray()
                                            buildString {
                                                append("Sheet: ").append(sheet.optString("name", "Data")).append("\n")
                                                for (rowIndex in 0 until rows.length()) {
                                                    val row = rows.optJSONArray(rowIndex) ?: JSONArray()
                                                    append((0 until row.length()).joinToString("\t") { row.optString(it) }).append("\n")
                                                }
                                            }.trimEnd()
                                        }
                                    }.orEmpty()
                                    val style = source?.optJSONObject("style")
                                    editBold = style?.optBoolean("bold", false) ?: false
                                    editItalic = style?.optBoolean("italic", false) ?: false
                                    isEditingContent = true
                                }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF21152F))) {
                                    Text(if (isRussian) "✎  Открыть Office-редактор" else "✎  Open Office editor", fontWeight = FontWeight.Bold)
                                }
                            } else {
                                OutlinedTextField(value = editTitle, onValueChange = { editTitle = it }, modifier = Modifier.fillMaxWidth(), label = { Text(if (isRussian) "Заголовок документа" else "Document title") }, shape = RoundedCornerShape(12.dp), colors = fieldColors())
                                OutlinedTextField(value = editSummary, onValueChange = { editSummary = it }, modifier = Modifier.fillMaxWidth().height(100.dp), label = { Text(if (isRussian) "Краткое описание" else "Summary") }, shape = RoundedCornerShape(12.dp), colors = fieldColors())
                                Text(if (isRussian) "Форматирование текста" else "Text formatting", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { editBold = !editBold }, colors = ButtonDefaults.buttonColors(containerColor = if (editBold) Accent else Panel, contentColor = if (editBold) Color(0xFF21152F) else TextPrimary)) { Text("B", fontWeight = FontWeight.Bold) }
                                    Button(onClick = { editItalic = !editItalic }, colors = ButtonDefaults.buttonColors(containerColor = if (editItalic) Accent else Panel, contentColor = if (editItalic) Color(0xFF21152F) else TextPrimary)) { Text("I", fontStyle = androidx.compose.ui.text.font.FontStyle.Italic) }
                                }
                                OutlinedTextField(value = editBody, onValueChange = { editBody = it }, modifier = Modifier.fillMaxWidth().height(230.dp), label = { Text(if (isRussian) "Текст документа" else "Document text") }, placeholder = { Text(if (isRussian) "Пустая строка разделяет абзацы" else "Separate paragraphs with a blank line") }, shape = RoundedCornerShape(12.dp), colors = fieldColors())
                                Text(if (isRussian) "Таблицы документа" else "Document tables", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                OutlinedTextField(value = editTables, onValueChange = { editTables = it }, modifier = Modifier.fillMaxWidth().height(150.dp), label = { Text(if (isRussian) "Название таблицы, затем строки через Tab" else "Table name, then tab-separated rows") }, placeholder = { Text("Overview\nMetric\tTarget\nGrowth\t12%") }, shape = RoundedCornerShape(12.dp), colors = fieldColors())
                                Text(if (isRussian) "Слайды презентации" else "Presentation slides", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                OutlinedTextField(value = editSlides, onValueChange = { editSlides = it }, modifier = Modifier.fillMaxWidth().height(160.dp), label = { Text(if (isRussian) "Заголовок слайда и пункты с - " else "Slide title and bullets prefixed with - ") }, placeholder = { Text("Introduction\n- First point\n- Second point\n\nNext slide\n- Another point") }, shape = RoundedCornerShape(12.dp), colors = fieldColors())
                                Text(if (isRussian) "Листы электронной таблицы" else "Spreadsheet sheets", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                OutlinedTextField(value = editSheets, onValueChange = { editSheets = it }, modifier = Modifier.fillMaxWidth().height(170.dp), label = { Text(if (isRussian) "Sheet: Имя, далее строки через Tab" else "Sheet: Name, then tab-separated rows") }, placeholder = { Text("Sheet: Budget\nItem\tAmount\nRent\t=SUM(B2:B2)") }, shape = RoundedCornerShape(12.dp), colors = fieldColors())
                                Text(if (isRussian) "Формулы Excel, начинающиеся с =, сохраняются как формулы. Блоки разделяются пустой строкой." else "Excel formulas beginning with = are kept as formulas. Separate blocks with a blank line.", color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
                                Button(
                                    onClick = {
                                        scope.launch {
                                            isSavingEdits = true
                                            versionMessage = ""
                                            try {
                                                val content = project.contentJson?.let { JSONObject(it) } ?: JSONObject()
                                                val sections = JSONArray()
                                                val paragraphs = editBody.trim().split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }
                                                sections.put(JSONObject().put("heading", "Content").put("body", JSONArray(paragraphs)))
                                                val tables = JSONArray()
                                                editTables.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotBlank() }.forEach { blockText ->
                                                    val lines = blockText.lines()
                                                    if (lines.size >= 2) {
                                                        val headers = JSONArray()
                                                        lines[1].split('\t').forEach { headers.put(it) }
                                                        val rows = JSONArray()
                                                        lines.drop(2).filter { it.isNotBlank() }.forEach { line ->
                                                            val row = JSONArray()
                                                            line.split('\t').forEach { row.put(it) }
                                                            rows.put(row)
                                                        }
                                                        tables.put(JSONObject().put("name", lines[0].take(120)).put("headers", headers).put("rows", rows))
                                                    }
                                                }
                                                val slides = JSONArray()
                                                editSlides.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotBlank() }.forEach { blockText ->
                                                    val lines = blockText.lines().filter { it.isNotBlank() }
                                                    if (lines.isNotEmpty()) {
                                                        val bullets = JSONArray()
                                                        lines.drop(1).filter { it.startsWith("- ") || it.startsWith("• ") }.forEach { bullets.put(it.drop(2).trim()) }
                                                        val previousSlides = content.optJSONArray("slides")
                                                        val previousNotes = previousSlides?.optJSONObject(slides.length())?.optString("notes").orEmpty()
                                                        slides.put(JSONObject().put("title", lines[0].take(180)).put("bullets", bullets).put("notes", previousNotes))
                                                    }
                                                }
                                                val sheets = JSONArray()
                                                editSheets.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotBlank() }.forEach { blockText ->
                                                    val lines = blockText.lines()
                                                    val name = lines.firstOrNull()?.removePrefix("Sheet: ")?.take(31)?.ifBlank { "Data" } ?: "Data"
                                                    val rows = JSONArray()
                                                    lines.drop(1).filter { it.isNotBlank() }.forEach { line ->
                                                        val row = JSONArray()
                                                        line.split('\t').forEach { row.put(it) }
                                                        rows.put(row)
                                                    }
                                                    sheets.put(JSONObject().put("name", name).put("rows", rows))
                                                }
                                                content.put("title", editTitle.trim())
                                                    .put("summary", editSummary.trim())
                                                    .put("sections", sections)
                                                    .put("tables", tables)
                                                    .put("slides", slides)
                                                    .put("sheets", sheets)
                                                    .put("style", JSONObject().put("bold", editBold).put("italic", editItalic).put("fontSize", 11))
                                                val saved = ProjectApi.createEditedVersion(project.rootProjectId, "Edited document, tables, slides and workbook", project.formats, content.toString())
                                                selectedProject = saved
                                                isEditingContent = false
                                                versions = ProjectApi.listVersions(project.rootProjectId)
                                                versionMessage = if (isRussian) "Изменения сохранены как версия v${saved.versionNumber}. Файлы собираются..." else "Edits saved as version v${saved.versionNumber}. Rebuilding files..."
                                            } catch (error: Exception) { versionMessage = error.message ?: if (isRussian) "Не удалось сохранить изменения." else "Could not save edits." }
                                            finally { isSavingEdits = false }
                                        }
                                    },
                                    enabled = editTitle.isNotBlank() && editSummary.isNotBlank() && editBody.isNotBlank() && !isSavingEdits,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF21152F))
                                ) { Text(if (isSavingEdits) { if (isRussian) "Сохраняем..." else "Saving..." } else { if (isRussian) "Сохранить новую версию" else "Save new version" }, fontWeight = FontWeight.Bold) }
                                Text(if (isRussian) "Отмена" else "Cancel", color = AccentBright, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { isEditingContent = false }.padding(vertical = 5.dp))
                            }
                            if (versionMessage.isNotBlank()) Text(versionMessage, color = AccentBright, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (project.contentJson != null && project.status == "completed") {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Accent.copy(alpha = 0.5f))) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (isRussian) "Просмотр Office-документов" else "Office document preview", color = AccentBright, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(if (isRussian) "Отдельные вкладки для текста, слайдов, таблиц и листов. Формулы отображаются как сохранены, без пересчёта." else "Dedicated views for text, slides, tables and workbook sheets. Formulas are displayed as stored and are not recalculated.", color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
                            Button(onClick = { officePreviewContent = project.contentJson; officePreviewTitle = project.name; officePreviewIsBinary = false; officePreviewOpen = true }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF21152F))) {
                                Text(if (isRussian) "Открыть Office-просмотр" else "Open Office preview", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            project.preview?.let { preview ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Accent.copy(alpha = 0.45f))) {
                        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text(if (isRussian) "Предпросмотр материала" else "Content preview", color = AccentBright, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            if (preview.title.isNotBlank()) Text(preview.title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            if (preview.summary.isNotBlank()) Text(preview.summary, color = TextMuted, fontSize = 12.sp, lineHeight = 18.sp)
                            preview.sections.forEach { section ->
                                if (section.heading.isNotBlank()) Text(section.heading, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                section.body.forEach { paragraph -> Text(paragraph, color = TextMuted, fontSize = 11.sp, lineHeight = 16.sp) }
                            }
                            preview.slides.forEach { slide ->
                                if (slide.title.isNotBlank()) Text(slide.title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                slide.bullets.forEach { bullet -> Text("•  $bullet", color = TextMuted, fontSize = 11.sp, lineHeight = 16.sp) }
                            }
                        }
                    }
                }
            }
            item { Text(if (isRussian) "Готовые файлы" else "Generated files", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
            if (project.artifacts.isEmpty()) {
                item { Text(if (isRussian) "Файлы появятся здесь после завершения генерации." else "Files will appear here when generation is complete.", color = TextMuted, fontSize = 12.sp) }
            } else {
                items(project.artifacts.size) { index ->
                    val artifact = project.artifacts[index]
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)) {
                        Row(Modifier.fillMaxWidth().clickable {
                            scope.launch {
                                downloadMessage = if (isRussian) "Получаем защищённую ссылку..." else "Requesting a protected download link..."
                                try {
                                    val extension = artifact.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                                    if (extension == "pdf") {
                                        val file = ProjectApi.downloadArtifact(project.id, index, context.cacheDir)
                                        previewFile?.delete()
                                        previewFile = file
                                        previewTitle = artifact.name
                                        downloadMessage = ""
                                    } else if (extension in setOf("docx", "pptx", "xlsx")) {
                                        val file = ProjectApi.downloadArtifact(project.id, index, context.cacheDir)
                                        try {
                                            val parsedContent = withContext(Dispatchers.IO) { OfficeBinaryParser.parse(file, artifact.name) }
                                            officePreviewContent = parsedContent
                                            officePreviewTitle = artifact.name
                                            officePreviewIsBinary = true
                                            officePreviewOpen = true
                                            downloadMessage = ""
                                        } finally {
                                            file.delete()
                                        }
                                    } else {
                                        val url = ProjectApi.getArtifactDownloadUrl(project.id, index)
                                        uriHandler.openUri(url)
                                        downloadMessage = if (isRussian) "Этот формат открыт во внешнем приложении." else "This format was opened in an external app."
                                    }
                                } catch (error: Exception) {
                                    downloadMessage = error.message ?: if (isRussian) "Не удалось получить файл." else "Could not retrieve the file."
                                }
                            }
                        }.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("↓", color = AccentBright, fontSize = 20.sp)
                            Text(artifact.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(if (isRussian) "Скачать" else "Download", color = AccentBright, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            if (project.history.isNotEmpty()) {
                item { Text(if (isRussian) "История генерации" else "Generation history", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
                items(project.history.size) { index ->
                    val event = project.history[index]
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(13.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(event.status, color = AccentBright, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(event.message, color = TextMuted, fontSize = 11.sp, lineHeight = 15.sp)
                            if (event.createdAt.isNotBlank()) Text(event.createdAt.replace("T", " ").substringBefore("."), color = TextMuted, fontSize = 9.sp)
                        }
                    }
                }
            }
            if (downloadMessage.isNotBlank()) item { Text(downloadMessage, color = AccentBright, fontSize = 12.sp) }
            item {
                Text(if (isRussian) "Обновить проект" else "Refresh project", color = AccentBright, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { openProject(project) }.padding(vertical = 8.dp))
            }
        }
        // Office binary artifacts are parsed off the UI thread by the bounded OOXML reader.
        if (officePreviewOpen && officePreviewContent != null) {
            OfficePreviewDialog(
                contentJson = officePreviewContent!!,
                title = officePreviewTitle,
                isRussian = isRussian,
                isBinaryArtifact = officePreviewIsBinary,
                onDismiss = { officePreviewOpen = false; officePreviewContent = null }
            )
        }
        if (previewFile != null) {
            PdfPreviewDialog(file = previewFile!!, title = previewTitle, isRussian = isRussian, onDismiss = {
                previewFile?.delete()
                previewFile = null
            })
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (isRussian) "Мои проекты" else "My projects", color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text(if (isRussian) "Все ваши рабочие материалы в одном месте." else "All your work in one place.", color = TextMuted, fontSize = 13.sp)
                    }
                    Text(if (isRussian) "Обновить" else "Refresh", color = AccentBright, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { scope.launch { loadProjects() } }.padding(8.dp))
                }
            }
            if (isLoading) {
                item { Text(if (isRussian) "Загружаем проекты..." else "Loading projects...", color = TextMuted, modifier = Modifier.padding(vertical = 28.dp)) }
            } else if (errorMessage.isNotBlank()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(if (isRussian) "Не удалось загрузить список" else "Could not load your library", color = TextPrimary, fontWeight = FontWeight.Bold)
                            Text(errorMessage, color = TextMuted, fontSize = 12.sp)
                            Text(if (isRussian) "Повторить" else "Try again", color = AccentBright, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { scope.launch { loadProjects() } }.padding(vertical = 4.dp))
                        }
                    }
                }
            } else if (projects.isEmpty()) {
                item { EmptyState(if (isRussian) "Проектов пока нет" else "No projects yet", if (isRussian) "Создайте первый проект — здесь появятся его статус и готовые файлы." else "Create your first project. Its status and generated files will appear here.", if (isRussian) "Создать проект" else "Create project", onClick = onCreate) }
            } else {
                items(projects, key = { it.id }) { item ->
                    Card(modifier = Modifier.clickable { openProject(item) }, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)) {
                        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(item.name, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text((if (isRussian) "Статус: " else "Status: ") + item.status, color = AccentBright, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            if (item.formats.isNotEmpty()) Text(item.formats.joinToString(" · "), color = TextMuted, fontSize = 11.sp)
                            if (item.message.isNotBlank()) Text(item.message, color = TextMuted, fontSize = 12.sp, lineHeight = 17.sp)
                            Text(if (isRussian) "Открыть проект  →" else "Open project  →", color = AccentBright, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
@Composable
private fun TemplatesScreen(isRussian: Boolean, onCreate: () -> Unit) {
    val templates = if (isRussian) listOf(
        "Учебный доклад" to "Структура, тезисы и список источников",
        "Бизнес-план" to "Рынок, стратегия, финансы и риски",
        "Исследовательский обзор" to "Вопросы, методология и проверка источников",
        "Презентация проекта" to "Слайды, визуальная логика и заметки"
    ) else listOf(
        "Study report" to "Structure, key points and references",
        "Business plan" to "Market, strategy, finance and risks",
        "Research review" to "Questions, methodology and source checks",
        "Project presentation" to "Slides, visual flow and speaker notes"
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(if (isRussian) "Шаблоны" else "Templates", color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(if (isRussian) "Начните с готовой структуры и адаптируйте её под задачу." else "Start with a structure and adapt it to your task.", color = TextMuted, fontSize = 13.sp)
        }
        items(templates) { template ->
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onCreate() },
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(16.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).background(PanelRaised, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                        Text("✧", color = AccentBright, fontSize = 20.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(template.first, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(template.second, color = TextMuted, fontSize = 11.sp)
                    }
                    Text("→", color = AccentBright, fontSize = 20.sp)
                }
            }
        }
    }
}

@Composable
private fun AuthScreen(
    isRussian: Boolean,
    onLanguage: () -> Unit,
    onAuthenticated: (AuthSessionDto) -> Unit
) {
    var isRegister by rememberSaveable { mutableStateOf(true) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var errorMessage by rememberSaveable { mutableStateOf("") }
    var isLoading by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Text(
                if (isRussian) "RU · EN" else "EN · RU",
                color = AccentBright,
                modifier = Modifier.clickable { onLanguage() }.padding(8.dp),
                fontSize = 12.sp
            )
        }
        Text("NEXORA", color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
        Text("AI OFFICE", color = AccentBright, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
        Spacer(Modifier.height(28.dp))
        Text(
            if (isRegister) {
                if (isRussian) "Создайте аккаунт" else "Create your account"
            } else {
                if (isRussian) "С возвращением" else "Welcome back"
            },
            color = TextPrimary,
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            if (isRussian) "Ваши проекты и документы будут доступны в личном пространстве."
            else "Your projects and documents will be available in your private workspace.",
            color = TextMuted,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            modifier = Modifier.padding(top = 7.dp, bottom = 22.dp)
        )
        FieldLabel(if (isRussian) "EMAIL" else "EMAIL")
        OutlinedTextField(
            value = email,
            onValueChange = { email = it; errorMessage = "" },
            modifier = Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 14.dp),
            singleLine = true,
            placeholder = { Text("name@example.com", color = TextMuted) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            shape = RoundedCornerShape(14.dp),
            colors = fieldColors()
        )
        FieldLabel(if (isRussian) "ПАРОЛЬ" else "PASSWORD")
        OutlinedTextField(
            value = password,
            onValueChange = { password = it; errorMessage = "" },
            modifier = Modifier.fillMaxWidth().padding(top = 7.dp),
            singleLine = true,
            placeholder = { Text(if (isRussian) "Не менее 12 символов" else "At least 12 characters", color = TextMuted) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            shape = RoundedCornerShape(14.dp),
            colors = fieldColors()
        )
        if (errorMessage.isNotBlank()) {
            Text(errorMessage, color = Color(0xFFFF9BBA), fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
        }
        Button(
            onClick = {
                scope.launch {
                    isLoading = true
                    errorMessage = ""
                    try {
                        val result = if (isRegister) {
                            ProjectApi.register(email, password)
                        } else {
                            ProjectApi.login(email, password)
                        }
                        onAuthenticated(result)
                    } catch (error: Exception) {
                        errorMessage = when (error.message) {
                            "invalid_credentials" -> if (isRussian) "Неверный email или пароль." else "Email or password is incorrect."
                            "email_already_registered" -> if (isRussian) "Этот email уже зарегистрирован. Войдите." else "This email is already registered. Please sign in."
                            "invalid_registration" -> if (isRussian) "Проверьте email и пароль (не менее 12 символов)." else "Check your email and password (at least 12 characters)."
                            "rate_limit_exceeded" -> if (isRussian) "Слишком много попыток. Попробуйте позже." else "Too many attempts. Please try again later."
                            else -> if (isRussian) "Не удалось связаться с сервером." else "Could not connect to the server."
                        }
                    } finally {
                        isLoading = false
                    }
                }
            },
            enabled = email.isNotBlank() && password.isNotBlank() && !isLoading,
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp).height(54.dp),
            shape = RoundedCornerShape(15.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Accent,
                contentColor = Color(0xFF21152F),
                disabledContainerColor = PanelRaised,
                disabledContentColor = TextMuted
            )
        ) {
            Text(
                when {
                    isLoading -> if (isRussian) "Подождите..." else "Please wait..."
                    isRegister && isRussian -> "Создать аккаунт"
                    isRegister -> "Create account"
                    isRussian -> "Войти"
                    else -> "Sign in"
                },
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            if (isRegister) {
                if (isRussian) "Уже есть аккаунт? Войти" else "Already have an account? Sign in"
            } else {
                if (isRussian) "Нет аккаунта? Зарегистрироваться" else "New to NEXORA? Create an account"
            },
            color = AccentBright,
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).clickable {
                isRegister = !isRegister
                errorMessage = ""
            }.padding(16.dp)
        )
    }
}

@Composable
private fun ProfileScreen(
    isRussian: Boolean,
    userEmail: String,
    onLanguage: () -> Unit,
    onLogout: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(if (isRussian) "Профиль" else "Profile", color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Card(
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(18.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)
        ) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(PanelRaised, CircleShape), contentAlignment = Alignment.Center) {
                    Text("✦", color = AccentBright, fontSize = 22.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(userEmail, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(if (isRussian) "Аккаунт NEXORA" else "NEXORA account", color = TextMuted, fontSize = 11.sp)
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth().clickable { onLanguage() },
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(14.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)
        ) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (isRussian) "Язык интерфейса" else "Interface language", color = TextPrimary, modifier = Modifier.weight(1f), fontSize = 14.sp)
                Text(if (isRussian) "Русский  ↔  English" else "English  ↔  Русский", color = AccentBright, fontSize = 12.sp)
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth().clickable { onLogout() },
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(14.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)
        ) {
            Text(
                if (isRussian) "Выйти из аккаунта" else "Sign out",
                color = Color(0xFFFF9BBA),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(16.dp)
            )
        }
        Text(if (isRussian) "Версия 1.0.0 · Ранний прототип" else "Version 1.0.0 · Early prototype", color = TextMuted, fontSize = 11.sp)
    }
}


@Composable
private fun PdfPreviewDialog(file: java.io.File, title: String, isRussian: Boolean, onDismiss: () -> Unit) {
    var pageIndex by remember(file) { mutableStateOf(0) }
    var pageCount by remember(file) { mutableStateOf(0) }
    var rendered by remember(file, pageIndex) { mutableStateOf<Bitmap?>(null) }
    var renderError by remember(file) { mutableStateOf("") }
    androidx.compose.runtime.DisposableEffect(file, pageIndex) {
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        var page: PdfRenderer.Page? = null
        try {
            descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(descriptor)
            pageCount = renderer.pageCount
            if (pageCount > 0) {
                page = renderer.openPage(pageIndex.coerceIn(0, pageCount - 1))
                val width = 1400
                val height = (width.toFloat() * page!!.height / page!!.width).toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                page!!.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                rendered = bitmap
                renderError = ""
            }
        } catch (error: Exception) {
            renderError = error.message ?: "pdf_preview_failed"
        }
        onDispose { page?.close(); renderer?.close(); descriptor?.close() }
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(modifier = Modifier.fillMaxWidth().height(650.dp), color = Panel, shape = RoundedCornerShape(20.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Stroke)) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (isRussian) "Закрыть" else "Close", color = AccentBright, modifier = Modifier.clickable { onDismiss() }.padding(8.dp), fontSize = 12.sp)
                }
                if (renderError.isNotBlank()) {
                    Text(if (isRussian) "Не удалось открыть PDF: $renderError" else "Could not open PDF: $renderError", color = Color(0xFFFF9BBA), fontSize = 12.sp)
                } else if (rendered != null) {
                    Box(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF282431), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Image(bitmap = rendered!!.asImageBitmap(), contentDescription = title, modifier = Modifier.fillMaxSize().padding(6.dp), contentScale = ContentScale.Fit)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(if (isRussian) "Страница ${pageIndex + 1} из $pageCount" else "Page ${pageIndex + 1} of $pageCount", color = TextMuted, fontSize = 11.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (isRussian) "Назад" else "Previous", color = if (pageIndex > 0) AccentBright else TextMuted, modifier = Modifier.clickable { if (pageIndex > 0) pageIndex-- }.padding(8.dp), fontSize = 11.sp)
                            Text(if (isRussian) "Далее" else "Next", color = if (pageIndex + 1 < pageCount) AccentBright else TextMuted, modifier = Modifier.clickable { if (pageIndex + 1 < pageCount) pageIndex++ }.padding(8.dp), fontSize = 11.sp)
                        }
                    }
                } else Text(if (isRussian) "Подготавливаем страницу..." else "Rendering page...", color = TextMuted)
            }
        }
    }
}
