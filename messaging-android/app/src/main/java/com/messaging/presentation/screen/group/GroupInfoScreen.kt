package com.messaging.presentation.screen.group

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.messaging.data.model.response.GroupMemberResponse
import com.messaging.presentation.navigation.Screen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupInfoScreen(navController: NavController, viewModel: GroupInfoViewModel = hiltViewModel()) {
    val group by viewModel.group.collectAsState()
    val loading by viewModel.isLoading.collectAsState()
    val busy by viewModel.isUpdating.collectAsState()
    val contactsLoading by viewModel.contactsLoading.collectAsState()
    val error by viewModel.error.collectAsState()
    val left by viewModel.leftGroup.collectAsState()
    val contacts by viewModel.addableContacts.collectAsState()
    val selected by viewModel.selectedNewMemberIds.collectAsState()
    var editing by remember { mutableStateOf(false) }
    var deleteOptions by remember { mutableStateOf(false) }
    var deleteForEveryone by remember { mutableStateOf<Boolean?>(null) }
    var leaving by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf<GroupMemberResponse?>(null) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(left) {
        if (left) navController.popBackStack(Screen.ChatList.route, false)
    }
    LaunchedEffect(error) {
        error?.let {
            snackbar.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long)
            viewModel.clearError()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(title = { Text("Group details") }, navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) { Icon(Icons.Default.ArrowBack, "Back") }
            }, actions = {
                IconButton(onClick = viewModel::loadGroup, enabled = !loading && !busy) { Icon(Icons.Default.Refresh, "Refresh group") }
            })
        }
    ) { padding ->
        val current = group
        if (current == null) {
            Column(Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                if (loading) CircularProgressIndicator() else {
                    Text(error ?: "Couldn't load this group.")
                    TextButton(onClick = viewModel::loadGroup) { Text("Retry") }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(current.groupName, style = MaterialTheme.typography.headlineMedium)
                        Text("${current.memberCount} members • ${if (current.isAdmin) "You are an admin" else "Member"}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(current.description?.takeIf { it.isNotBlank() } ?: "No group description yet.",
                            style = MaterialTheme.typography.bodyMedium)
                        if (current.isAdmin) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { editing = true }, enabled = !busy) {
                                Icon(Icons.Default.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Edit details")
                            }
                            OutlinedButton(onClick = { adding = true; viewModel.openAddMembers() }, enabled = !busy) {
                                Icon(Icons.Default.PersonAdd, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Add members")
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Divider()
                    Text("Members", Modifier.padding(horizontal = 24.dp, vertical = 16.dp), fontWeight = FontWeight.SemiBold)
                }
                items(current.members, key = { it.user.id }) { member ->
                    ListItem(
                        headlineContent = { Text(if (member.user.id == viewModel.currentUserId) "You" else member.user.displayName,
                            maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(if (member.isAdmin) "Admin" else "Member") },
                        leadingContent = { Icon(Icons.Default.Person, null) },
                        trailingContent = {
                            if (current.isAdmin) IconButton(onClick = { managing = member }, enabled = !busy) {
                                Icon(Icons.Default.MoreVert, "Manage ${member.user.username}")
                            }
                        }
                    )
                }
                item {
                    Divider(Modifier.padding(vertical = 16.dp))
                    if (current.isAdmin) TextButton(onClick = { deleteOptions = true }, enabled = !busy,
                        modifier = Modifier.padding(horizontal = 16.dp)) {
                        Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(8.dp)); Text("Delete group", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { leaving = true }, enabled = !busy, modifier = Modifier.padding(horizontal = 16.dp)) {
                        Icon(Icons.Default.ExitToApp, null, tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(8.dp)); Text("Leave group", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (editing && group != null) {
        var name by remember { mutableStateOf(group!!.groupName) }
        var description by remember { mutableStateOf(group!!.description.orEmpty()) }
        AlertDialog(onDismissRequest = { if (!busy) editing = false }, title = { Text("Edit group") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { if (it.length <= 100) name = it }, label = { Text("Group name") }, singleLine = true, enabled = !busy)
                OutlinedTextField(description, { if (it.length <= 1000) description = it }, label = { Text("Description") }, maxLines = 5, enabled = !busy)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(onClick = { viewModel.updateDetails(name, description) { editing = false } }, enabled = !busy && name.isNotBlank()) { Text("Save") }
        }, dismissButton = { TextButton(onClick = { editing = false }, enabled = !busy) { Text("Cancel") } })
    }

    managing?.let { member ->
        AlertDialog(onDismissRequest = { managing = null }, title = { Text("Manage ${member.user.username}") },
            text = { Text("Admins can edit group details and manage members. Removing a member ends their access to the group.") },
            confirmButton = {
                Column {
                    TextButton(onClick = { viewModel.setAdmin(member.user.id, !member.isAdmin); managing = null }, enabled = !busy) {
                        Text(if (member.isAdmin) "Remove admin role" else "Make admin")
                    }
                    if (member.user.id != viewModel.currentUserId) TextButton(onClick = {
                        viewModel.removeMember(member.user.id); managing = null
                    }, enabled = !busy) { Text("Remove member", color = MaterialTheme.colorScheme.error) }
                }
            }, dismissButton = { TextButton(onClick = { managing = null }) { Text("Cancel") } })
    }

    if (deleteOptions) AlertDialog(onDismissRequest = { deleteOptions = false },
        title = { Text("Delete group") },
        text = { Text("Choose whether to remove this conversation from your list or close the group for everyone.") },
        confirmButton = {
            Column {
                TextButton(onClick = { deleteOptions = false; deleteForEveryone = false }) { Text("Delete from my chat list") }
                TextButton(onClick = { deleteOptions = false; deleteForEveryone = true }) {
                    Text("Delete for everyone", color = MaterialTheme.colorScheme.error)
                }
            }
        }, dismissButton = { TextButton(onClick = { deleteOptions = false }) { Text("Cancel") } })

    deleteForEveryone?.let { everyone ->
        AlertDialog(onDismissRequest = { if (!busy) deleteForEveryone = null },
            title = { Text(if (everyone) "Delete group for everyone?" else "Delete from your chat list?") },
            text = { Text(if (everyone)
                "This closes the group for all members. Nobody can send new messages or access its history through the app. This cannot be undone. Previously downloaded files and offline copies are not erased."
                else "This removes the conversation and its messages from your device. You remain a member, and new messages can bring the group back. Other members are not affected.") },
            confirmButton = { TextButton(onClick = { deleteForEveryone = null; viewModel.deleteGroup(everyone) }, enabled = !busy) {
                Text(if (everyone) "Delete for everyone" else "Delete for me", color = MaterialTheme.colorScheme.error)
            } }, dismissButton = { TextButton(onClick = { deleteForEveryone = null }, enabled = !busy) { Text("Cancel") } })
    }

    if (leaving) AlertDialog(onDismissRequest = { leaving = false }, title = { Text("Leave this group?") },
        text = { Text("You will stop receiving group messages. If you are the last admin, another member will become admin.") },
        confirmButton = { TextButton(onClick = { leaving = false; viewModel.leaveGroup() }, enabled = !busy) { Text("Leave") } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancel") } })

    if (adding) ModalBottomSheet(onDismissRequest = { if (!busy) adding = false }) {
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Add members", style = MaterialTheme.typography.titleLarge)
            Text("Groups support up to 100 members.", style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (contactsLoading) CircularProgressIndicator() else if (contacts.isEmpty()) {
                Text("No more contacts to add.")
                TextButton(onClick = viewModel::openAddMembers) { Text("Refresh contacts") }
            } else {
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(contacts, key = { it.id }) { contact ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { viewModel.toggleNewMemberSelection(contact.id) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(contact.id in selected, { viewModel.toggleNewMemberSelection(contact.id) }, enabled = !busy)
                            Text(contact.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Button(onClick = { viewModel.confirmAddMembers { adding = false } },
                    enabled = !busy && selected.isNotEmpty() && selected.size + (group?.memberCount ?: 0) <= 100,
                    modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Adding…" else "Add ${selected.size} members") }
            }
        }
    }
}
