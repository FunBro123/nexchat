package ru.nexchat.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF050A14)
private val Panel = Color(0xFF111A2A)
private val Muted = Color(0xFF8491A8)
private val Accent = Color(0xFF665BFF)
private val Cyan = Color(0xFF25C8F2)
private val Green = Color(0xFF45D69A)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NexChatApp() }
    }
}

private data class ChatItem(
    val name: String, val preview: String, val time: String,
    val color: Color, val unread: Int = 0, val online: Boolean = false,
    val group: Boolean = false
)

@Composable
private fun NexChatApp() {
    val chats = remember {
        listOf(
            ChatItem("Александр", "Отлично, договорились!", "12:48", Color(0xFFB36BCE), 2, true),
            ChatItem("Семья ❤️", "Мама: Будете к ужину?", "12:21", Color(0xFFDF8B74), 1, group = true),
            ChatItem("Данил", "Отправил фотографию", "11:56", Color(0xFF5AA6C9), online = true),
            ChatItem("Наши", "Илья: Всем привет!", "Вчера", Color(0xFF8A82D8), group = true),
            ChatItem("София", "Голосовое сообщение · 0:18", "Вчера", Color(0xFFCB8BA8))
        )
    }
    var page by remember { mutableStateOf("login") }
    var tab by remember { mutableStateOf("Все") }
    var selectedChat by remember { mutableStateOf<ChatItem?>(null) }
    var phone by remember { mutableStateOf("") }
    var otp by remember { mutableStateOf("") }
    var otpSent by remember { mutableStateOf(false) }
    var authBusy by remember { mutableStateOf(false) }
    var authMessage by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var demoMessages by remember { mutableStateOf(listOf("Привет! Это предварительный макет переписки.", "Когда будет готов сервер, здесь появятся настоящие сообщения.")) }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Accent, secondary = Cyan, background = Bg, surface = Panel,
        onBackground = Color.White, onSurface = Color.White
    )) {
        Box(Modifier.fillMaxSize().background(Bg)) {
            Box(Modifier.fillMaxWidth().height(260.dp).background(
                Brush.verticalGradient(listOf(Color(0xFF075A78).copy(alpha = .52f), Bg.copy(alpha = 0f)))
            ))
            when (page) {
                "login" -> PhoneLogin(
                    phone = phone,
                    onPhoneChange = { phone = it },
                    code = otp,
                    onCodeChange = { otp = it },
                    codeSent = otpSent,
                    busy = authBusy,
                    message = authMessage,
                    onSendCode = {
                        val normalized = phone.filter { it.isDigit() || it == '+' }
                        if (!normalized.startsWith("+") || normalized.count { it.isDigit() } !in 8..15) {
                            authMessage = "Введи номер в международном формате, например +49123456789."
                        } else {
                            authBusy = true
                            authMessage = ""
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { SupabaseAuth.requestSmsCode(normalized) }
                                authBusy = false
                                authMessage = result.message
                                if (result.success) otpSent = true
                            }
                        }
                    },
                    onVerifyCode = {
                        val normalized = phone.filter { it.isDigit() || it == '+' }
                        if (otp.length != 6 || !otp.all { it.isDigit() }) {
                            authMessage = "Введи шестизначный код из SMS."
                        } else {
                            authBusy = true
                            authMessage = ""
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { SupabaseAuth.verifySmsCode(normalized, otp) }
                                authBusy = false
                                authMessage = result.message
                                if (result.success) page = "home"
                            }
                        }
                    }
                )
                "home" -> HomeScreen(
                    chats = chats, tab = tab, onTab = { tab = it },
                    search = search, onSearch = { search = it },
                    onOpenChat = { selectedChat = it; page = "chat" },
                    onProfile = { page = "profile" },
                    onCalls = { page = "calls" }
                )
                "chat" -> ChatScreen(
                    chat = selectedChat,
                    messages = demoMessages,
                    draft = draft,
                    onDraft = { draft = it },
                    onSend = {
                        if (draft.isNotBlank()) {
                            demoMessages = demoMessages + draft.trim()
                            draft = ""
                        }
                    },
                    onBack = { page = "home" }
                )
                "profile" -> SimplePage("Профиль", "Аккаунт будет связан с номером телефона после настройки SMS-сервера.", onBack = { page = "home" }) {
                    InfoCard("Безопасность", "Не публикуйте коды подтверждения и личные данные.")
                    InfoCard("Ваш номер", if (phone.isBlank()) "Не указан" else phone)
                    InfoCard("Статус", "Режим предварительного просмотра")
                }
                "calls" -> SimplePage("Звонки", "Здесь появятся аудио- и видеозвонки после подключения серверной инфраструктуры.", onBack = { page = "home" }) {
                    InfoCard("Звонки", "Функция пока не подключена")
                }
                else -> PhoneLogin(phone, { phone = it }, otp, { otp = it }, otpSent, authBusy, authMessage, {}, {})
            }
        }
    }
}

@Composable
private fun PhoneLogin(
    phone: String, onPhoneChange: (String) -> Unit,
    code: String, onCodeChange: (String) -> Unit,
    codeSent: Boolean, busy: Boolean, message: String,
    onSendCode: () -> Unit, onVerifyCode: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(86.dp).clip(RoundedCornerShape(28.dp)).background(Brush.linearGradient(listOf(Accent, Cyan))), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.ChatBubble, null, tint = Color.White, modifier = Modifier.size(42.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text("NEXCHAT", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
        Text("ТВОИ ЛЮДИ. ТВОЁ ОБЩЕНИЕ.", color = Muted, fontSize = 10.sp, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(42.dp))
        Text(if (codeSent) "Подтверждение номера" else "Вход по номеру", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text(if (codeSent) "Введи шестизначный код из SMS" else "Укажи номер в международном формате",
            color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 9.dp, bottom = 22.dp))
        OutlinedTextField(
            value = phone, onValueChange = onPhoneChange, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("+49 123 456 789", color = Muted) },
            leadingIcon = { Text("☎", color = Cyan, modifier = Modifier.padding(start = 12.dp)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            singleLine = true, enabled = !codeSent && !busy,
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Cyan, unfocusedBorderColor = Color(0xFF29364C),
                focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Cyan),
            shape = RoundedCornerShape(18.dp)
        )
        if (codeSent) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = code, onValueChange = { onCodeChange(it.filter(Char::isDigit).take(6)) },
                modifier = Modifier.fillMaxWidth(), placeholder = { Text("123456", color = Muted) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true, enabled = !busy,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Cyan, unfocusedBorderColor = Color(0xFF29364C),
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Cyan),
                shape = RoundedCornerShape(18.dp)
            )
        }
        if (message.isNotBlank()) {
            Text(message, color = if (message.contains("подтверждён")) Green else Color(0xFFFFC477),
                fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        }
        Spacer(Modifier.height(22.dp))
        GradientButton(if (busy) "Подожди…" else if (codeSent) "Подтвердить код" else "Получить SMS-код",
            onClick = if (busy) ({}) else if (codeSent) onVerifyCode else onSendCode)
        Text(if (codeSent) "Если SMS не пришло, проверь номер и настройки SMS-провайдера."
            else "SMS отправляется через Supabase Auth. Могут действовать ограничения.",
            color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 14.dp))
    }
}

@Composable
private fun HomeScreen(
    chats: List<ChatItem>, tab: String, onTab: (String) -> Unit,
    search: String, onSearch: (String) -> Unit,
    onOpenChat: (ChatItem) -> Unit, onProfile: () -> Unit, onCalls: () -> Unit
) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("NEXCHAT", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                Text("ТВОЁ ОБЩЕНИЕ — БЛИЖЕ", color = Muted, fontSize = 9.sp, letterSpacing = 1.4.sp)
            }
            IconButton(onClick = onProfile) { Icon(Icons.Default.Settings, "Настройки", tint = Color.White) }
        }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Истории", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("Скоро", color = Cyan, fontSize = 11.sp)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            StoryAvatar("Вы", Color(0xFF6D63E9), true)
            StoryAvatar("Аня", Color(0xFFCF7FAD))
            StoryAvatar("Данил", Color(0xFF55A9C8))
            StoryAvatar("София", Color(0xFFD68B78))
            StoryAvatar("Илья", Color(0xFF8D82D7))
        }
        Spacer(Modifier.height(22.dp))
        Text("Сообщения", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 22.dp))
        OutlinedTextField(
            value = search, onValueChange = onSearch, modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            placeholder = { Text("Поиск чатов", color = Muted) },
            leadingIcon = { Icon(Icons.Default.Search, null, tint = Muted) },
            singleLine = true, shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Accent, unfocusedBorderColor = Color(0xFF29364C), focusedTextColor = Color.White, unfocusedTextColor = Color.White)
        )
        Row(Modifier.padding(horizontal = 18.dp, vertical = 4.dp).clip(CircleShape).background(Panel).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf("Все", "Непрочитанные", "Запросы").forEach { item ->
                val active = tab == item
                Box(Modifier.clip(CircleShape).background(if (active) Brush.horizontalGradient(listOf(Accent, Cyan)) else Brush.linearGradient(listOf(Panel, Panel))).clickable { onTab(item) }.padding(horizontal = 13.dp, vertical = 9.dp)) {
                    Text(item, color = if (active) Color.White else Muted, fontSize = 10.sp)
                }
            }
        }
        val filtered = chats.filter {
            (tab != "Непрочитанные" || it.unread > 0) &&
            (tab != "Запросы") &&
            (it.name.contains(search, true) || it.preview.contains(search, true))
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 8.dp)) {
            if (filtered.isEmpty()) item { Text(if (tab == "Запросы") "Запросов пока нет" else "Ничего не найдено", color = Muted, modifier = Modifier.padding(24.dp)) }
            items(filtered) { chat -> ChatRow(chat) { onOpenChat(chat) } }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp).clip(RoundedCornerShape(22.dp)).background(Panel).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Add, null, tint = Cyan)
            Text("Новое сообщение", color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
            Box(Modifier.size(42.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Accent, Cyan))), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.ChatBubble, null, tint = Color.White)
            }
        }
        NavigationBar(containerColor = Color(0xFF080F1C)) {
            NavigationBarItem(selected = true, onClick = { }, icon = { Icon(Icons.Default.ChatBubble, null) }, label = { Text("Чаты") })
            NavigationBarItem(selected = false, onClick = onCalls, icon = { Icon(Icons.Default.Call, null) }, label = { Text("Звонки") })
            NavigationBarItem(selected = false, onClick = onProfile, icon = { Icon(Icons.Default.Person, null) }, label = { Text("Профиль") })
        }
    }
}

@Composable
private fun ChatScreen(chat: ChatItem?, messages: List<String>, draft: String, onDraft: (String) -> Unit, onSend: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Avatar(chat?.name ?: "?", chat?.color ?: Accent, 44)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(chat?.name ?: "Чат", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(if (chat?.online == true) "В сети" else "Предварительный просмотр", color = if (chat?.online == true) Green else Muted, fontSize = 11.sp)
            }
            IconButton(onClick = { }) { Icon(Icons.Default.Call, "Позвонить", tint = Cyan) }
        }
        HorizontalDivider(color = Color(0xFF1B2638))
        Text("Это демонстрационная переписка. Сообщения пока не отправляются другим пользователям.", color = Color(0xFFDFB56B), fontSize = 10.sp, modifier = Modifier.fillMaxWidth().padding(12.dp))
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 10.dp)) {
            items(messages) { message ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(message, color = Color.White, fontSize = 13.sp, modifier = Modifier.widthIn(max = 290.dp).clip(RoundedCornerShape(18.dp)).background(Brush.horizontalGradient(listOf(Accent.copy(alpha = .9f), Color(0xFF344A8A)))).padding(13.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(24.dp)).background(Panel).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = draft, onValueChange = onDraft, modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…", color = Muted) }, singleLine = true, shape = RoundedCornerShape(22.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Accent, unfocusedBorderColor = Panel, focusedTextColor = Color.White, unfocusedTextColor = Color.White))
            IconButton(onClick = onSend) { Icon(Icons.Default.Send, "Добавить в предпросмотр", tint = Cyan) }
        }
    }
}

@Composable
private fun SimplePage(title: String, subtitle: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Text(title, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        }
        Text(subtitle, color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
        content()
    }
}

@Composable
private fun InfoCard(title: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(18.dp)).background(Panel).padding(16.dp)) {
        Text(title, color = Muted, fontSize = 11.sp)
        Text(value, color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 5.dp))
    }
}

@Composable
private fun StoryAvatar(name: String, color: Color, own: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(58.dp)) {
        Box {
            Avatar(name, color, 54)
            if (own) Box(Modifier.align(Alignment.BottomEnd).size(18.dp).clip(CircleShape).background(Cyan), contentAlignment = Alignment.Center) { Text("+", color = Color.White, fontSize = 13.sp) }
        }
        Spacer(Modifier.height(6.dp))
        Text(name, color = Muted, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun Avatar(name: String, color: Color, size: Int) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(Brush.linearGradient(listOf(color, Accent))), contentAlignment = Alignment.Center) {
        Text(name.take(1), color = Color.White, fontSize = (size / 2.5).sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ChatRow(chat: ChatItem, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Avatar(chat.name, chat.color, 52)
            if (chat.online) Box(Modifier.align(Alignment.BottomEnd).size(13.dp).clip(CircleShape).background(Green).padding(2.dp).clip(CircleShape).background(Bg))
        }
        Column(Modifier.weight(1f).padding(start = 13.dp)) {
            Text(chat.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(Modifier.height(4.dp))
            Text(chat.preview, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(chat.time, color = Muted, fontSize = 10.sp)
            if (chat.unread > 0) {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.size(19.dp).clip(CircleShape).background(Brush.horizontalGradient(listOf(Accent, Cyan))), contentAlignment = Alignment.Center) {
                    Text(chat.unread.toString(), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun GradientButton(label: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(18.dp)).background(Brush.horizontalGradient(listOf(Accent, Cyan))).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontWeight = FontWeight.Bold)
    }
}
