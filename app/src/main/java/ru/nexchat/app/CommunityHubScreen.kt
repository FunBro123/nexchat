package ru.nexchat.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CommunityBg = Color(0xFF050A14)
private val CommunityPanel = Color(0xFF111A2A)
private val CommunityMuted = Color(0xFF8491A8)
private val CommunityAccent = Color(0xFF25C8F2)

@Composable
fun CommunityHubScreen(
    accessToken: String,
    userId: String,
    onBack: () -> Unit
) {
    var communities by remember { mutableStateOf(emptyList<NexCommunity>()) }
    var memberships by remember { mutableStateOf(emptyMap<String, String>()) }
    var selectedCommunity by remember { mutableStateOf<NexCommunity?>(null) }
    var channels by remember { mutableStateOf(emptyList<NexCommunityChannel>()) }
    var members by remember { mutableStateOf(emptyList<NexCommunityMember>()) }
    var selectedChannel by remember { mutableStateOf<NexCommunityChannel?>(null) }
    var messages by remember { mutableStateOf(emptyList<NexCommunityMessage>()) }
    var draft by remember { mutableStateOf("") }
    var screen by remember { mutableStateOf("directory") }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newDescription by remember { mutableStateOf("") }
    var channelName by remember { mutableStateOf("") }
    var channelDescription by remember { mutableStateOf("") }
    var newCommunityPrivate by remember { mutableStateOf(false) }
    var inviteCode by remember { mutableStateOf("") }
    var generatedInvite by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    suspend fun reloadDirectory() {
        val loaded = withContext(Dispatchers.IO) { SupabaseChat.loadCommunities(accessToken) }
        if (loaded.success) communities = loaded.value.orEmpty() else notice = loaded.message
        val joined = withContext(Dispatchers.IO) { SupabaseChat.loadCommunityMemberships(accessToken, userId) }
        if (joined.success) memberships = joined.value.orEmpty() else notice = joined.message
    }

    suspend fun reloadChannels(communityId: String) {
        val loaded = withContext(Dispatchers.IO) { SupabaseChat.loadCommunityChannels(accessToken, communityId) }
        if (loaded.success) channels = loaded.value.orEmpty() else notice = loaded.message
    }

    suspend fun reloadMembers(communityId: String) {
        val loaded = withContext(Dispatchers.IO) { SupabaseChat.loadCommunityMembers(accessToken, communityId) }
        if (loaded.success) members = loaded.value.orEmpty() else notice = loaded.message
    }

    LaunchedEffect(accessToken, userId) { reloadDirectory() }

    LaunchedEffect(accessToken, selectedChannel?.id, screen) {
        val channel = selectedChannel
        if (screen == "channel" && channel != null) {
            while (true) {
                val loaded = withContext(Dispatchers.IO) { SupabaseChat.loadCommunityMessages(accessToken, channel.id) }
                if (loaded.success) messages = loaded.value.orEmpty() else notice = loaded.message
                delay(4000)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(CommunityBg).statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                when (screen) {
                    "channel" -> screen = "channels"
                    "channels" -> { screen = "directory"; selectedCommunity = null; selectedChannel = null }
                    else -> onBack()
                }
            }) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Column {
                Text(
                    when (screen) {
                        "channels" -> selectedCommunity?.name ?: "Сообщество"
                        "channel" -> "# ${selectedChannel?.name.orEmpty()}"
                        else -> "Сообщества"
                    },
                    color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold
                )
                if (screen != "directory") Text(selectedCommunity?.name ?: "", color = CommunityMuted, fontSize = 10.sp)
            }
        }

        when (screen) {
            "directory" -> {
                OutlinedTextField(
                    value = newName, onValueChange = { newName = it.take(80) },
                    label = { Text("Название сообщества") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newDescription, onValueChange = { newDescription = it.take(2000) },
                    label = { Text("Описание") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    minLines = 2, maxLines = 3
                )
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Приватное сообщество", color = Color.White, modifier = Modifier.weight(1f))
                    Switch(checked = newCommunityPrivate, onCheckedChange = { newCommunityPrivate = it })
                }
                Button(
                    onClick = {
                        busy = true; notice = ""
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                SupabaseChat.createCommunity(accessToken, userId, newName.trim(), newDescription.trim(),
                                    if (newCommunityPrivate) "private" else "public")
                            }
                            if (result.success) {
                                reloadDirectory()
                                selectedCommunity = communities.firstOrNull { it.id == result.value }
                                if (selectedCommunity != null) {
                                    reloadChannels(selectedCommunity!!.id)
                                    reloadMembers(selectedCommunity!!.id)
                                    screen = "channels"
                                } else notice = "Сообщество создано. Обнови список, чтобы открыть его."
                                newName = ""; newDescription = ""
                            } else notice = result.message
                            busy = false
                        }
                    },
                    enabled = !busy && newName.trim().length >= 2,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) { Text(if (busy) "Подожди…" else "Создать сообщество") }

                OutlinedTextField(value = inviteCode, onValueChange = { inviteCode = it.take(36) },
                    label = { Text("Код приглашения") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                Button(onClick = {
                    busy = true; notice = ""
                    scope.launch {
                        val joined = withContext(Dispatchers.IO) {
                            SupabaseChat.redeemCommunityInvite(accessToken, inviteCode.trim())
                        }
                        if (joined.success && joined.value != null) {
                            reloadDirectory()
                            val found = communities.firstOrNull { it.id == joined.value }
                            if (found != null) {
                                selectedCommunity = found
                                reloadChannels(found.id)
                                reloadMembers(found.id)
                                screen = "channels"
                                inviteCode = ""
                            } else notice = "Приглашение принято. Обнови список сообществ."
                        } else notice = joined.message
                        busy = false
                    }
                }, enabled = !busy && inviteCode.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text("Вступить по приглашению")
                }
                Text("Доступные сообщества", color = Color.White, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
                if (communities.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("Пока нет сообществ. Создай первое.", color = CommunityMuted)
                    }
                } else {
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                        items(communities, key = { it.id }) { community ->
                            val role = memberships[community.id]
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(CommunityPanel).padding(14.dp)) {
                                Text(community.name, color = Color.White, fontWeight = FontWeight.Bold)
                                if (community.description.isNotBlank()) Text(community.description, color = CommunityMuted,
                                    fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text((if (community.visibility == "private") "Приватное" else "Открытое") +
                                        if (role == null) " сообщество" else " · $role",
                                        color = CommunityMuted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    TextButton(
                                        enabled = !busy,
                                        onClick = {
                                            busy = true
                                            scope.launch {
                                                if (role == null) {
                                                    val joined = withContext(Dispatchers.IO) {
                                                        SupabaseChat.joinCommunity(accessToken, community.id, userId)
                                                    }
                                                    if (!joined.success) notice = joined.message
                                                    else reloadDirectory()
                                                }
                                                if (role != null || memberships[community.id] != null) {
                                                    selectedCommunity = community
                                                    reloadChannels(community.id)
                                                    reloadMembers(community.id)
                                                    screen = "channels"
                                                }
                                                busy = false
                                            }
                                        }
                                    ) { Text(if (role == null) "Вступить" else "Открыть", color = CommunityAccent) }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }

            "channels" -> {
                val community = selectedCommunity
                if (community != null && memberships[community.id] in setOf("owner", "admin")) {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Приватность: ${if (community.visibility == "private") "закрытое" else "открытое"}",
                            color = CommunityMuted, modifier = Modifier.weight(1f))
                        TextButton(enabled = !busy && memberships[community.id] == "owner", onClick = {
                            busy = true
                            scope.launch {
                                val next = if (community.visibility == "private") "public" else "private"
                                val changed = withContext(Dispatchers.IO) {
                                    SupabaseChat.setCommunityVisibility(accessToken, community.id, next)
                                }
                                if (changed.success) {
                                    selectedCommunity = community.copy(visibility = next)
                                    reloadDirectory()
                                    notice = "Приватность обновлена."
                                } else notice = changed.message
                                busy = false
                            }
                        }) { Text("Изменить") }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Приглашение на 365 дней · до 500 вступлений", color = CommunityMuted,
                            fontSize = 10.sp, modifier = Modifier.weight(1f))
                        TextButton(enabled = !busy, onClick = {
                            busy = true; generatedInvite = ""
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    SupabaseChat.createCommunityInvite(accessToken, community.id)
                                }
                                if (result.success) generatedInvite = result.value.orEmpty()
                                else notice = result.message
                                busy = false
                            }
                        }) { Text("Создать код") }
                    }
                    if (generatedInvite.isNotBlank()) {
                        Text("Код: $generatedInvite", color = CommunityAccent, fontSize = 12.sp)
                    }
                    OutlinedTextField(value = channelName, onValueChange = { channelName = it.take(80) },
                        label = { Text("Название канала") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = channelDescription, onValueChange = { channelDescription = it.take(1000) },
                        label = { Text("Описание канала") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    Button(onClick = {
                        busy = true
                        scope.launch {
                            val created = withContext(Dispatchers.IO) {
                                SupabaseChat.createCommunityChannel(accessToken, community.id, userId, channelName.trim(), channelDescription.trim())
                            }
                            if (created.success) {
                                reloadChannels(community.id)
                                channelName = ""; channelDescription = ""; notice = "Канал создан."
                            } else notice = created.message
                            busy = false
                        }
                    }, enabled = !busy && channelName.trim().length >= 2,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Создать канал") }
                }
                if (community != null && memberships[community.id] in setOf("owner", "admin")) {
                    Text("Участники · ${members.size}", color = Color.White, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                    Column(Modifier.fillMaxWidth().heightIn(max = 190.dp).clip(RoundedCornerShape(12.dp))
                        .background(CommunityPanel).padding(horizontal = 10.dp, vertical = 4.dp)) {
                        members.forEach { member ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(member.userId.take(12) + "…", color = Color.White, fontSize = 11.sp)
                                    Text(member.role, color = CommunityMuted, fontSize = 10.sp)
                                }
                                if (memberships[community.id] == "owner" && member.role != "owner") {
                                    TextButton(enabled = !busy, onClick = {
                                        busy = true
                                        scope.launch {
                                            val nextRole = if (member.role == "admin") "member" else "admin"
                                            val result = withContext(Dispatchers.IO) {
                                                SupabaseChat.updateCommunityMemberRole(accessToken, community.id, member.userId, nextRole)
                                            }
                                            if (result.success) reloadMembers(community.id) else notice = result.message
                                            busy = false
                                        }
                                    }) { Text(if (member.role == "admin") "Снять админа" else "Сделать админом", fontSize = 10.sp) }
                                }
                                if (member.role == "member" || (memberships[community.id] == "owner" && member.role == "admin")) {
                                    TextButton(enabled = !busy && member.userId != userId, onClick = {
                                        busy = true
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                SupabaseChat.removeCommunityMember(accessToken, community.id, member.userId)
                                            }
                                            if (result.success) {
                                                reloadMembers(community.id)
                                                reloadDirectory()
                                            } else notice = result.message
                                            busy = false
                                        }
                                    }) { Text("Удалить", color = Color(0xFFFF8585), fontSize = 10.sp) }
                                }
                            }
                        }
                    }
                }
                if (channels.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("Каналов пока нет", color = CommunityMuted)
                    }
                } else {
                    LazyColumn(Modifier.weight(1f).padding(top = 10.dp)) {
                        items(channels, key = { it.id }) { channel ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CommunityPanel)
                                .clickable { selectedChannel = channel; messages = emptyList(); draft = ""; screen = "channel" }
                                .padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("#", color = CommunityAccent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(channel.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    if (channel.description.isNotBlank()) Text(channel.description, color = CommunityMuted, fontSize = 11.sp)
                                }
                                Text("Открыть", color = CommunityAccent, fontSize = 11.sp)
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }

            "channel" -> {
                if (messages.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("В этом канале пока нет сообщений", color = CommunityMuted)
                    }
                } else {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(messages, key = { it.id }) { message ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(12.dp)).background(CommunityPanel).padding(12.dp)) {
                                Text(if (message.senderId == userId) "Вы" else "Участник · ${message.senderId.take(8)}",
                                    color = CommunityAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                Text(message.body, color = Color.White, modifier = Modifier.padding(top = 4.dp))
                                Text(message.createdAt.replace("T", " ").take(16), color = CommunityMuted, fontSize = 9.sp,
                                    modifier = Modifier.align(Alignment.End).padding(top = 4.dp))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().background(Color(0xFF080F1C)).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = draft, onValueChange = { draft = it.take(10000) },
                        modifier = Modifier.weight(1f), placeholder = { Text("Сообщение в канал…") }, maxLines = 4)
                    IconButton(enabled = draft.isNotBlank() && !busy, onClick = {
                        val text = draft.trim()
                        busy = true
                        scope.launch {
                            val sent = withContext(Dispatchers.IO) {
                                SupabaseChat.sendCommunityMessage(accessToken, selectedChannel!!.id, userId, text)
                            }
                            if (sent.success) {
                                draft = ""
                                val loaded = withContext(Dispatchers.IO) {
                                    SupabaseChat.loadCommunityMessages(accessToken, selectedChannel!!.id)
                                }
                                if (loaded.success) messages = loaded.value.orEmpty()
                                notice = ""
                            } else notice = sent.message
                            busy = false
                        }
                    }) { Icon(Icons.Default.Send, "Отправить", tint = CommunityAccent) }
                }
            }
        }
        if (notice.isNotBlank()) Text(notice, color = CommunityAccent, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}
