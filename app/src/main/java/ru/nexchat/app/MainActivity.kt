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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Background = Color(0xFF050A14)
private val Panel = Color(0xFF111A2A)
private val Muted = Color(0xFF8491A8)
private val Accent = Color(0xFF665BFF)
private val Cyan = Color(0xFF25C8F2)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NexChatApp() }
    }
}

private data class Chat(val name: String, val message: String, val time: String, val color: Color, val unread: Int = 0, val online: Boolean = false)

@Composable
private fun NexChatApp() {
    var selectedTab by remember { mutableStateOf("Все") }
    var page by remember { mutableStateOf("chats") }
    val chats = listOf(
        Chat("Александр", "Отлично, договорились!", "12:48", Color(0xFFB36BCE), 2, true),
        Chat("Семья ❤️", "Мама: Будете к ужину?", "12:21", Color(0xFFDF8B74), 1),
        Chat("Данил", "Отправил фотографию", "11:56", Color(0xFF5AA6C9), 0, true),
        Chat("Наши", "Илья: Всем привет!", "Вчера", Color(0xFF8A82D8), 0),
        Chat("София", "Голосовое сообщение · 0:18", "Вчера", Color(0xFFCB8BA8))
    )
    MaterialTheme(colorScheme = darkColorScheme(
        background = Background, surface = Panel, primary = Accent,
        secondary = Cyan, onBackground = Color.White, onSurface = Color.White
    )) {
        Box(Modifier.fillMaxSize().background(Background)) {
            Box(Modifier.fillMaxWidth().height(250.dp).background(
                Brush.verticalGradient(listOf(Color(0xFF075A78).copy(alpha = .55f), Background.copy(alpha = 0f)))
            ))
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("NEXCHAT", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                        Text(if (page == "chats") "ТВОЁ ОБЩЕНИЕ — БЛИЖЕ" else "ТВОЁ ПРОСТРАНСТВО", color = Muted, fontSize = 9.sp, letterSpacing = 1.5.sp)
                    }
                    IconButton(onClick = { }) { Icon(Icons.Default.Search, "Поиск", tint = Color.White) }
                    IconButton(onClick = { page = "profile" }) { Icon(Icons.Default.Settings, "Настройки", tint = Color.White) }
                }
                if (page == "chats") {
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Истории", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("Все истории  ›", color = Cyan, fontSize = 12.sp)
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                        StoryAvatar("Вы", Color(0xFF6D63E9), true)
                        StoryAvatar("Аня", Color(0xFFCF7FAD))
                        StoryAvatar("Данил", Color(0xFF55A9C8))
                        StoryAvatar("София", Color(0xFFD68B78))
                        StoryAvatar("Илья", Color(0xFF8D82D7))
                    }
                    Spacer(Modifier.height(24.dp))
                    Text("Сообщения", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 22.dp))
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp).clip(CircleShape).background(Panel).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Все", "Непрочитанные", "Запросы").forEach { tab ->
                            val active = selectedTab == tab
                            Box(Modifier.clip(CircleShape).background(if (active) Brush.horizontalGradient(listOf(Accent, Cyan)) else Brush.linearGradient(listOf(Panel, Panel))).clickable { selectedTab = tab }.padding(horizontal = 15.dp, vertical = 10.dp)) {
                                Text(tab, color = if (active) Color.White else Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                        items(chats.filter { selectedTab != "Непрочитанные" || it.unread > 0 }) { chat -> ChatRow(chat) }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp).clip(RoundedCornerShape(24.dp)).background(Panel).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Add, null, tint = Cyan)
                        Text("Новое сообщение", color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
                        Box(Modifier.size(42.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Accent, Cyan))), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.ChatBubble, null, tint = Color.White)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Профиль", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text("Настройки аккаунта появятся здесь", color = Muted)
                        Text("Вход по номеру телефона будет подключён на следующем этапе.", color = Muted)
                    }
                }
                NavigationBar(containerColor = Color(0xFF080F1C)) {
                    NavigationBarItem(selected = page == "chats", onClick = { page = "chats" }, icon = { Icon(Icons.Default.ChatBubble, null) }, label = { Text("Чаты") })
                    NavigationBarItem(selected = false, onClick = { }, icon = { Icon(Icons.Default.Call, null) }, label = { Text("Звонки") })
                    NavigationBarItem(selected = page == "profile", onClick = { page = "profile" }, icon = { Icon(Icons.Default.Person, null) }, label = { Text("Профиль") })
                }
            }
        }
    }
}

@Composable
private fun StoryAvatar(name: String, color: Color, own: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(58.dp)) {
        Box(Modifier.size(54.dp).clip(CircleShape).background(Brush.linearGradient(listOf(color, Accent))).padding(2.dp).clip(CircleShape).background(Background), contentAlignment = Alignment.Center) {
            Text(name.take(1), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (own) Box(Modifier.align(Alignment.BottomEnd).size(18.dp).clip(CircleShape).background(Cyan), contentAlignment = Alignment.Center) { Text("+", color = Color.White, fontSize = 13.sp) }
        }
        Spacer(Modifier.height(6.dp))
        Text(name, color = Muted, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun ChatRow(chat: Chat) {
    Row(Modifier.fillMaxWidth().clickable { }.padding(horizontal = 20.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Box(Modifier.size(52.dp).clip(CircleShape).background(Brush.linearGradient(listOf(chat.color, Accent))), contentAlignment = Alignment.Center) {
                Text(chat.name.take(1), color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            }
            if (chat.online) Box(Modifier.align(Alignment.BottomEnd).size(13.dp).clip(CircleShape).background(Color(0xFF45D69A)).padding(2.dp).clip(CircleShape).background(Background))
        }
        Column(Modifier.weight(1f).padding(start = 13.dp)) {
            Text(chat.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(Modifier.height(4.dp))
            Text(chat.message, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
