package app.kosh.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.kosh.AppLock
import app.kosh.data.VaultCodec
import app.kosh.data.VaultCustomField
import app.kosh.data.VaultDedup
import app.kosh.data.VaultFieldSpec
import app.kosh.data.VaultItem
import app.kosh.data.VaultItemType
import app.kosh.data.VaultSchemas
import java.util.UUID

@Composable
fun VaultScreen(
    items: List<VaultItem>,
    cloudSignedIn: Boolean,
    onBack: () -> Unit,
    onSave: (VaultItem) -> Unit,
    onDelete: (VaultItem) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onReplaceAll: (List<VaultItem>, String) -> Unit = { _, _ -> },
    onExportExcel: () -> Unit,
    onExportJson: () -> Unit,
    onImport: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val canDeviceLock = remember { AppLock.canLock(context) }

    // Gate Vault behind device biometrics/PIN when available, and re-lock on pause.
    var unlocked by remember { mutableStateOf(!canDeviceLock) }
    var authError by remember { mutableStateOf<String?>(null) }

    fun requestUnlock() {
        if (!canDeviceLock) {
            unlocked = true
            return
        }
        authError = null
        AppLock.authenticate(
            context = context,
            title = "Unlock Secure Vault",
            subtitle = "Confirm it's you to view passwords, bank & card details",
            onSuccess = {
                unlocked = true
                authError = null
            },
            onError = { err ->
                authError = err ?: "Authentication cancelled"
            },
        )
    }

    LaunchedEffect(Unit) {
        if (canDeviceLock && !unlocked) {
            requestUnlock()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (canDeviceLock) unlocked = false
    }

    // Prevent screenshots and recent-apps preview while inside the Secure Vault.
    DisposableEffect(context) {
        val window = (context as? Activity)?.window
        val hadSecure = window != null && (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (!hadSecure) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    var search by remember { mutableStateOf("") }
    // null = All, "FAV" = Favorites, or VaultItemType.name
    var filterKey by remember { mutableStateOf<String?>(null) }
    var viewingId by remember { mutableStateOf<String?>(null) }
    var editingItem by remember { mutableStateOf<VaultItem?>(null) }
    var addingType by remember { mutableStateOf<VaultItemType?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var showDedup by remember { mutableStateOf(false) }

    val dupGroups = remember(items) { VaultDedup.findGroups(items) }
    val dupCount = remember(dupGroups) { dupGroups.sumOf { it.removeCount } }
    val viewingItem = remember(items, viewingId) { items.firstOrNull { it.id == viewingId } }

    fun copyValue(label: String, value: String, secret: Boolean) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText(label, value)
        if (secret && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onNotify("Copied $label")
    }

    if (!unlocked) {
        Column(Modifier.fillMaxSize().background(K.bg)) {
            TopBar("Secure Vault", onBack)
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier.size(76.dp).clip(CircleShape).background(K.surfaceHi).border(1.dp, K.line, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Lock, null, tint = K.accent, modifier = Modifier.size(34.dp))
                }
                Spacer(Modifier.height(18.dp))
                Text("Vault is locked", style = MaterialTheme.typography.headlineSmall, color = K.text)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Verify with your fingerprint, face, or screen PIN to view saved passwords, bank accounts, cards, and IDs.",
                    color = K.dim,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (authError != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(authError!!, color = K.neg, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(24.dp))
                PrimaryButton("Unlock Vault", onClick = ::requestUnlock, modifier = Modifier.widthIn(max = 240.dp))
            }
        }
        return
    }

    val filtered = remember(items, search, filterKey) {
        items.filter { item ->
            val typeOk = when (filterKey) {
                null -> true
                "FAV" -> item.favorite
                else -> item.type.name == filterKey
            }
            typeOk && item.matchesQuery(search)
        }
    }

    val countsByType = remember(items) {
        items.groupingBy { it.type }.eachCount()
    }

    Scaffold(
        containerColor = K.bg,
        contentColor = K.text,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    val preset = VaultItemType.entries.firstOrNull { it.name == filterKey } ?: VaultItemType.LOGIN
                    addingType = preset
                },
                containerColor = K.accent,
                contentColor = K.onAccent,
                shape = CircleShape,
            ) {
                Icon(Icons.Rounded.Add, "Add to Vault")
            }
        },
    ) { innerPad ->
        Column(Modifier.fillMaxSize().background(K.bg)) {
            TopBar(
                title = "Secure Vault",
                onBack = onBack,
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Rounded.MoreVert, "Vault options", tint = K.dim)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (dupCount > 0) "Remove duplicates ($dupCount)"
                                        else "Remove duplicates"
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    if (dupGroups.isEmpty()) onNotify("No duplicate items found")
                                    else showDedup = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Import Excel / CSV / JSON") },
                                onClick = { menuOpen = false; onImport() },
                            )
                            DropdownMenuItem(
                                text = { Text("Export Excel (.xlsx)") },
                                onClick = { menuOpen = false; onExportExcel() },
                            )
                            DropdownMenuItem(
                                text = { Text("Export JSON") },
                                onClick = { menuOpen = false; onExportJson() },
                            )
                            if (canDeviceLock) {
                                DropdownMenuItem(
                                    text = { Text("Lock Vault now") },
                                    onClick = { menuOpen = false; unlocked = false },
                                )
                            }
                        }
                    }
                },
            )

            LazyColumn(
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 4.dp,
                    bottom = innerPad.calculateBottomPadding() + 92.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Status / security banner
                item {
                    Panel(
                        color = K.accent.copy(alpha = if (K.isDark) 0.10f else 0.08f),
                        padding = 14.dp,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(K.accent.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.Shield, null, tint = K.accent, modifier = Modifier.size(20.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${items.size} saved ${if (items.size == 1) "item" else "items"}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    buildString {
                                        append(if (cloudSignedIn) "Synced with your Kosh account" else "Saved offline on this device")
                                        append(" · Screen capture blocked")
                                    },
                                    color = K.dim,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }

                if (dupCount > 0) {
                    item {
                        Panel(
                            onClick = { showDedup = true },
                            color = K.warn.copy(alpha = if (K.isDark) 0.14f else 0.10f),
                            padding = 12.dp,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.AutoFixHigh, null, tint = K.warn, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "$dupCount duplicate ${if (dupCount == 1) "entry" else "entries"} found",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        "Tap to preview & merge safely without losing fields",
                                        color = K.dim,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Text("Clean", color = K.warn, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // Search field
                item {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Search logins, banks, cards, IDs, tags…") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        leadingIcon = { Icon(Icons.Rounded.Search, null, tint = K.dim) },
                        trailingIcon = if (search.isNotEmpty()) {
                            {
                                IconButton(onClick = { search = "" }) {
                                    Icon(Icons.Rounded.Close, "Clear search", tint = K.dim)
                                }
                            }
                        } else null,
                    )
                }

                // Category filter chips
                item {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Chip("All (${items.size})", filterKey == null, { filterKey = null })
                        val favCount = items.count { it.favorite }
                        if (favCount > 0 || filterKey == "FAV") {
                            Chip("★ Favorites ($favCount)", filterKey == "FAV", { filterKey = "FAV" })
                        }
                        VaultItemType.entries.forEach { t ->
                            val c = countsByType[t] ?: 0
                            Chip("${t.emoji} ${t.label}" + if (c > 0) " ($c)" else "", filterKey == t.name, { filterKey = t.name })
                        }
                    }
                }

                // Quick-add grid when vault is empty
                if (items.isEmpty()) {
                    item {
                        Panel {
                            Text("Keep critical details safe & handy", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Store website logins, bank account numbers & IFSC, credit/debit card details, government IDs, and secure notes — synced between your phone and Kosh Desktop.",
                                color = K.dim,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.height(14.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                VaultItemType.entries.forEach { t ->
                                    Chip("+ ${t.emoji} ${t.singular}", false, { addingType = t })
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            OutlinedButton(
                                onClick = onImport,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Import from Excel (.xlsx / .csv)")
                            }
                        }
                    }
                } else if (filtered.isEmpty()) {
                    item {
                        EmptyNote("No vault items match your search or filter.")
                    }
                } else {
                    items(filtered, key = { it.id }) { item ->
                        VaultListCard(
                            item = item,
                            onClick = { viewingId = item.id },
                            onToggleFavorite = { onToggleFavorite(item.id) },
                            onQuickCopy = {
                                val quick = quickCopyTarget(item)
                                if (quick != null) {
                                    copyValue(quick.first, quick.second, quick.third)
                                } else {
                                    viewingId = item.id
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (viewingItem != null) {
        VaultDetailSheet(
            item = viewingItem,
            onDismiss = { viewingId = null },
            onToggleFavorite = { onToggleFavorite(viewingItem.id) },
            onEdit = {
                val target = viewingItem
                viewingId = null
                editingItem = target
            },
            onDelete = {
                val target = viewingItem
                viewingId = null
                onDelete(target)
            },
            onCopy = ::copyValue,
            onOpenUrl = { rawUrl ->
                val url = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) rawUrl else "https://$rawUrl"
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { onNotify("Couldn't open link") }
            },
        )
    }

    val editorInitial = editingItem
    val editorNewType = addingType
    if (editorInitial != null || editorNewType != null) {
        VaultEditorSheet(
            initial = editorInitial,
            initialType = editorInitial?.type ?: editorNewType ?: VaultItemType.LOGIN,
            onDismiss = {
                editingItem = null
                addingType = null
            },
            onSave = { saved ->
                onSave(saved)
                editingItem = null
                addingType = null
                viewingId = saved.id
            },
            onDelete = editorInitial?.let { existing ->
                {
                    editingItem = null
                    addingType = null
                    onDelete(existing)
                }
            },
        )
    }

    if (showDedup) {
        VaultDedupSheet(
            groups = dupGroups,
            onDismiss = { showDedup = false },
            onConfirm = { chosen ->
                val removed = chosen.sumOf { it.removeCount }
                val next = VaultDedup.applyRemoval(items, chosen)
                showDedup = false
                if (removed > 0) {
                    onReplaceAll(next, "Removed $removed duplicate ${if (removed == 1) "item" else "items"}")
                }
            },
        )
    }
}

@Composable
private fun VaultDedupSheet(
    groups: List<VaultDedup.DuplicateGroup>,
    onDismiss: () -> Unit,
    onConfirm: (List<VaultDedup.DuplicateGroup>) -> Unit,
) {
    var selected by remember(groups) { mutableStateOf(groups.map { it.key }.toSet()) }
    val chosenGroups = groups.filter { it.key in selected }
    val removeTotal = chosenGroups.sumOf { it.removeCount }

    Sheet("Remove duplicates", onDismiss) {
        Text(
            "Grouped by website + username, account/card number, or title. Missing fields, tags, custom fields, and notes are merged into the newest copy.",
            style = MaterialTheme.typography.bodySmall,
            color = K.dim,
        )
        if (groups.size > 1) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${chosenGroups.size} of ${groups.size} groups selected",
                    style = MaterialTheme.typography.labelMedium,
                    color = K.dim,
                )
                TextButton(
                    onClick = {
                        selected = if (selected.size == groups.size) emptySet()
                        else groups.map { it.key }.toSet()
                    },
                ) {
                    Text(if (selected.size == groups.size) "Deselect all" else "Select all")
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEach { group ->
                val isChecked = group.key in selected
                Panel(
                    onClick = {
                        selected = if (isChecked) selected - group.key else selected + group.key
                    },
                    color = if (isChecked) K.surfaceHi else K.surface,
                    padding = 12.dp,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = { checked ->
                                selected = if (checked) selected + group.key else selected - group.key
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        EmojiBadge(group.merged.type.emoji, size = 36.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                group.merged.title.ifBlank { group.merged.type.singular },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${group.items.size} copies → 1 · ${group.merged.displaySubtitle()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = K.dim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (group.hasPasswordConflict) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "Different passwords/PINs — keeps newest",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = K.warn,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        PrimaryButton(
            text = if (removeTotal > 0) "Merge & remove $removeTotal ${if (removeTotal == 1) "duplicate" else "duplicates"}"
            else "Select at least one group",
            enabled = removeTotal > 0,
            onClick = { onConfirm(chosenGroups) },
        )
    }
}

private fun quickCopyTarget(item: VaultItem): Triple<String, String, Boolean>? = when (item.type) {
    VaultItemType.LOGIN -> item.fields["password"]?.takeIf { it.isNotBlank() }?.let { Triple("Password", it, true) }
        ?: item.fields["username"]?.takeIf { it.isNotBlank() }?.let { Triple("Username", it, false) }
    VaultItemType.BANK -> item.fields["accountNumber"]?.takeIf { it.isNotBlank() }?.let { Triple("Account Number", it, true) }
        ?: item.fields["ifsc"]?.takeIf { it.isNotBlank() }?.let { Triple("IFSC", it, false) }
    VaultItemType.CARD -> item.fields["cardNumber"]?.takeIf { it.isNotBlank() }?.let { Triple("Card Number", it, true) }
    VaultItemType.IDENTITY -> item.fields["idNumber"]?.takeIf { it.isNotBlank() }?.let { Triple("ID Number", it, true) }
    VaultItemType.NOTE -> item.notes.takeIf { it.isNotBlank() }?.let { Triple("Note", it, true) }
}

@Composable
private fun VaultListCard(
    item: VaultItem,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onQuickCopy: () -> Unit,
) {
    Panel(onClick = onClick, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EmojiBadge(item.type.emoji, size = 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(K.surfaceHi)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(item.type.singular, style = MaterialTheme.typography.labelSmall, color = K.dim)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    item.displaySubtitle(),
                    style = MaterialTheme.typography.bodySmall,
                    color = K.dim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.tags.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        item.tags.joinToString(" ") { "#$it" },
                        style = MaterialTheme.typography.labelSmall,
                        color = K.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(38.dp)) {
                Icon(
                    if (item.favorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    contentDescription = "Favorite",
                    tint = if (item.favorite) Color(0xFFF5B971) else K.dim,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (quickCopyTarget(item) != null) {
                IconButton(onClick = onQuickCopy, modifier = Modifier.size(38.dp)) {
                    Icon(
                        Icons.Rounded.ContentCopy,
                        contentDescription = "Quick copy",
                        tint = K.dim,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VaultDetailSheet(
    item: VaultItem,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopy: (label: String, value: String, secret: Boolean) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    var revealedKeys by remember(item.id) { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun toggleReveal(key: String) {
        revealedKeys = if (key in revealedKeys) revealedKeys - key else revealedKeys + key
    }

    Sheet(
        title = "${item.type.emoji} ${item.title}",
        onDismiss = onDismiss,
        headerAction = {
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    if (item.favorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    "Toggle favorite",
                    tint = if (item.favorite) Color(0xFFF5B971) else K.dim,
                )
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Rounded.Edit, "Edit", tint = K.accent)
            }
        },
        footer = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.height(48.dp),
                ) {
                    Icon(Icons.Rounded.Delete, null, tint = K.neg, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Delete", color = K.neg)
                }
                Button(
                    onClick = onEdit,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Edit item")
                }
            }
        },
    ) {
        // Visual Credit / Debit card preview for CARD items
        if (item.type == VaultItemType.CARD) {
            val numRevealed = "cardNumber" in revealedKeys
            val cvvRevealed = "cvv" in revealedKeys
            val rawNum = item.fields["cardNumber"].orEmpty()
            val displayNum = when {
                rawNum.isBlank() -> "•••• •••• •••• ••••"
                numRevealed -> VaultCodec.formatCardNumber(rawNum)
                else -> VaultCodec.maskSecret(rawNum, keepLast4 = true)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        Brush.linearGradient(
                            if (K.isDark) listOf(Color(0xFF1F2B25), Color(0xFF131A17))
                            else listOf(Color(0xFF1F4B3F), Color(0xFF142E27))
                        )
                    )
                    .border(1.dp, K.accent.copy(alpha = 0.35f), RoundedCornerShape(22.dp))
                    .padding(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            item.fields["bankName"].orEmpty().ifBlank { item.title },
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            listOfNotNull(
                                item.fields["network"]?.takeIf { it.isNotBlank() },
                                item.fields["cardCategory"]?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ").ifBlank { "CARD" },
                            color = Color(0xFFC8F169),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        displayNum,
                        color = Color.White,
                        fontSize = 19.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.clickable { toggleReveal("cardNumber") },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("CARDHOLDER", color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp)
                            Text(
                                item.fields["cardholderName"].orEmpty().ifBlank { "—" },
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("EXPIRES", color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp)
                            Text(
                                item.fields["expiry"].orEmpty().ifBlank { "—" },
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier = Modifier.clickable { toggleReveal("cvv") },
                        ) {
                            Text("CVV", color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp)
                            Text(
                                item.fields["cvv"]?.takeIf { it.isNotBlank() }?.let { if (cvvRevealed) it else "•••" } ?: "—",
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }
        }

        // Structured fields
        val specs = VaultSchemas.fieldsFor(item.type)
        val populatedSpecs = specs.filter { !item.fields[it.key].isNullOrBlank() }
        if (populatedSpecs.isNotEmpty()) {
            Panel(padding = 0.dp) {
                populatedSpecs.forEachIndexed { idx, spec ->
                    if (idx > 0) Divider()
                    val rawVal = item.fields[spec.key].orEmpty()
                    val isRevealed = !spec.secret || spec.key in revealedKeys
                    val displayVal = when {
                        !isRevealed -> VaultCodec.maskSecret(rawVal, keepLast4 = spec.isCardNumber || spec.key == "accountNumber")
                        spec.isCardNumber -> VaultCodec.formatCardNumber(rawVal)
                        else -> rawVal
                    }
                    VaultDetailRow(
                        label = spec.label,
                        displayValue = displayVal,
                        monospace = spec.secret || spec.isCardNumber || spec.key == "ifsc" || spec.key == "swift",
                        secret = spec.secret,
                        revealed = isRevealed,
                        onToggleReveal = if (spec.secret) ({ toggleReveal(spec.key) }) else null,
                        onCopy = { onCopy(spec.label, rawVal, spec.secret) },
                        onOpenUrl = if (spec.isUrl) ({ onOpenUrl(rawVal) }) else null,
                    )
                }
            }
        }

        // Custom fields
        if (item.customFields.isNotEmpty()) {
            Label("Custom fields")
            Panel(padding = 0.dp) {
                item.customFields.forEachIndexed { idx, cf ->
                    if (idx > 0) Divider()
                    val key = "cf:${cf.id}"
                    val isRevealed = !cf.secret || key in revealedKeys
                    VaultDetailRow(
                        label = cf.label.ifBlank { "Field ${idx + 1}" },
                        displayValue = if (isRevealed) cf.value else VaultCodec.maskSecret(cf.value),
                        monospace = cf.secret,
                        secret = cf.secret,
                        revealed = isRevealed,
                        onToggleReveal = if (cf.secret) ({ toggleReveal(key) }) else null,
                        onCopy = { onCopy(cf.label.ifBlank { "Value" }, cf.value, cf.secret) },
                        onOpenUrl = null,
                    )
                }
            }
        }

        // Secure Notes
        if (item.notes.isNotBlank()) {
            val notesRevealed = "notes" in revealedKeys || item.type != VaultItemType.NOTE
            Label("Notes")
            Panel(padding = 14.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        if (notesRevealed) item.notes else "••••••••••••••••••••••••",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (item.type == VaultItemType.NOTE) {
                        IconButton(onClick = { toggleReveal("notes") }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                if (notesRevealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                "Reveal notes",
                                tint = K.dim,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    IconButton(onClick = { onCopy("Notes", item.notes, true) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.ContentCopy, "Copy notes", tint = K.dim, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Tags
        if (item.tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item.tags.forEach { tag ->
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(K.surfaceHi)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("#$tag", style = MaterialTheme.typography.labelMedium, color = K.accent)
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete “${item.title}”?") },
            text = { Text("This removes it from your Secure Vault and syncs the deletion to your other devices.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) {
                    Text("Delete", color = K.neg)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun VaultDetailRow(
    label: String,
    displayValue: String,
    monospace: Boolean,
    secret: Boolean,
    revealed: Boolean,
    onToggleReveal: (() -> Unit)?,
    onCopy: () -> Unit,
    onOpenUrl: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = K.dim)
            Spacer(Modifier.height(2.dp))
            Text(
                displayValue,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                ),
                fontWeight = FontWeight.Medium,
            )
        }
        if (onOpenUrl != null) {
            IconButton(onClick = onOpenUrl, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open link", tint = K.dim, modifier = Modifier.size(18.dp))
            }
        }
        if (secret && onToggleReveal != null) {
            IconButton(onClick = onToggleReveal, modifier = Modifier.size(36.dp)) {
                Icon(
                    if (revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    if (revealed) "Hide" else "Show",
                    tint = if (revealed) K.accent else K.dim,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.ContentCopy, "Copy $label", tint = K.dim, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun VaultEditorSheet(
    initial: VaultItem?,
    initialType: VaultItemType,
    onDismiss: () -> Unit,
    onSave: (VaultItem) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var type by remember(initial, initialType) { mutableStateOf(initial?.type ?: initialType) }
    var title by remember(initial) { mutableStateOf(initial?.title ?: "") }
    var favorite by remember(initial) { mutableStateOf(initial?.favorite ?: false) }
    var tagsText by remember(initial) { mutableStateOf(initial?.tags?.joinToString(", ") ?: "") }
    var notes by remember(initial) { mutableStateOf(initial?.notes ?: "") }

    val fieldValues = remember(initial) {
        mutableStateMapOf<String, String>().apply {
            initial?.fields?.forEach { (k, v) -> put(k, v) }
        }
    }
    val customFields = remember(initial) {
        mutableStateListOf<VaultCustomField>().apply {
            initial?.customFields?.let { addAll(it) }
        }
    }
    var visibleSecrets by remember { mutableStateOf(setOf<String>()) }
    var generatorTargetKey by remember { mutableStateOf<String?>(null) }
    var genLength by remember { mutableIntStateOf(16) }
    var genSymbols by remember { mutableStateOf(true) }

    val specs = VaultSchemas.fieldsFor(type)
    val canSave = title.trim().isNotEmpty()

    Sheet(
        title = if (initial == null) "Add to Vault" else "Edit Vault Item",
        onDismiss = onDismiss,
        headerAction = {
            IconButton(onClick = { favorite = !favorite }) {
                Icon(
                    if (favorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    "Favorite",
                    tint = if (favorite) Color(0xFFF5B971) else K.dim,
                )
            }
        },
        footer = {
            PrimaryButton(
                text = if (initial == null) "Save to Vault" else "Save changes",
                enabled = canSave,
                onClick = {
                    val cleanedFields = LinkedHashMap<String, String>()
                    specs.forEach { s ->
                        val v = fieldValues[s.key]?.trim().orEmpty()
                        if (v.isNotEmpty()) cleanedFields[s.key] = v
                    }
                    // Preserve any extra keys from previous type if user switched types
                    fieldValues.forEach { (k, v) ->
                        val trimmed = v.trim()
                        if (trimmed.isNotEmpty() && !cleanedFields.containsKey(k)) {
                            cleanedFields[k] = trimmed
                        }
                    }
                    val cleanedCustom = customFields
                        .map { it.copy(label = it.label.trim(), value = it.value.trim()) }
                        .filter { it.label.isNotEmpty() || it.value.isNotEmpty() }
                    val parsedTags = tagsText.split(",", " ").map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()
                    val now = System.currentTimeMillis()
                    onSave(
                        VaultItem(
                            id = initial?.id ?: UUID.randomUUID().toString(),
                            type = type,
                            title = title.trim(),
                            favorite = favorite,
                            tags = parsedTags,
                            fields = cleanedFields,
                            customFields = cleanedCustom,
                            notes = notes.trim(),
                            createdAt = initial?.createdAt ?: now,
                            updatedAt = now,
                        )
                    )
                },
            )
            if (onDelete != null) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DangerText("Delete item", onClick = onDelete)
                }
            }
        },
    ) {
        // Type picker
        Label("Category")
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VaultItemType.entries.forEach { t ->
                Chip("${t.emoji} ${t.singular}", type == t, { type = t })
            }
        }

        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Title *") },
            placeholder = {
                Text(
                    when (type) {
                        VaultItemType.LOGIN -> "e.g., Gmail, Amazon, Zerodha"
                        VaultItemType.BANK -> "e.g., HDFC Salary Account"
                        VaultItemType.CARD -> "e.g., ICICI Amazon Pay Credit Card"
                        VaultItemType.IDENTITY -> "e.g., PAN Card, Passport"
                        VaultItemType.NOTE -> "e.g., Wi-Fi & Backup Recovery Codes"
                    }
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )

        // Dynamic fields for chosen type
        specs.forEach { spec ->
            val currentVal = fieldValues[spec.key] ?: ""
            val isVisible = !spec.secret || spec.key in visibleSecrets
            OutlinedTextField(
                value = currentVal,
                onValueChange = { fieldValues[spec.key] = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(spec.label) },
                placeholder = if (spec.placeholder.isNotEmpty()) ({ Text(spec.placeholder) }) else null,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                visualTransformation = if (isVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = when {
                        spec.isPassword -> KeyboardType.Password
                        spec.isUrl -> KeyboardType.Uri
                        spec.isCardNumber || spec.key == "cvv" || spec.key == "pin" || spec.key == "upiPin" || spec.key == "atmPin" -> KeyboardType.NumberPassword
                        else -> KeyboardType.Text
                    },
                ),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (spec.isPassword) {
                            IconButton(
                                onClick = {
                                    generatorTargetKey = if (generatorTargetKey == spec.key) null else spec.key
                                },
                            ) {
                                Icon(
                                    Icons.Rounded.AutoFixHigh,
                                    "Generate password",
                                    tint = if (generatorTargetKey == spec.key) K.accent else K.dim,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                        if (spec.secret) {
                            IconButton(
                                onClick = {
                                    visibleSecrets = if (spec.key in visibleSecrets) visibleSecrets - spec.key else visibleSecrets + spec.key
                                },
                            ) {
                                Icon(
                                    if (isVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    if (isVisible) "Hide" else "Show",
                                    tint = K.dim,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                },
            )

            // Inline Password Generator panel
            if (spec.isPassword && generatorTargetKey == spec.key) {
                Panel(color = K.surfaceHi, padding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Key, null, tint = K.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Password generator", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text("$genLength chars", style = MaterialTheme.typography.labelMedium, color = K.accent)
                    }
                    Slider(
                        value = genLength.toFloat(),
                        onValueChange = { genLength = it.toInt() },
                        valueRange = 10f..32f,
                        steps = 21,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = genSymbols, onCheckedChange = { genSymbols = it })
                        Text("Include symbols (!@#\$%)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        FilledTonalButton(
                            onClick = {
                                fieldValues[spec.key] = VaultCodec.generatePassword(length = genLength, symbols = genSymbols)
                                visibleSecrets = visibleSecrets + spec.key
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Generate")
                        }
                    }
                }
            }
        }

        // Secure Notes
        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
            label = { Text(if (type == VaultItemType.NOTE) "Secure Note" else "Notes / Recovery Info") },
            placeholder = { Text("Add extra details, security questions, recovery codes…") },
            minLines = 3,
            maxLines = 8,
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )

        // Custom key-value fields
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("Custom fields", Modifier.weight(1f))
            TextButton(
                onClick = { customFields.add(VaultCustomField(label = "", value = "", secret = false)) },
            ) {
                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add field")
            }
        }
        customFields.forEachIndexed { idx, cf ->
            Panel(color = K.surfaceHi, padding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = cf.label,
                        onValueChange = { customFields[idx] = cf.copy(label = it) },
                        label = { Text("Field name") },
                        placeholder = { Text("e.g., Security Q, UPI ID, Nominee") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { customFields.removeAt(idx) }) {
                        Icon(Icons.Rounded.Close, "Remove field", tint = K.neg, modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = cf.value,
                    onValueChange = { customFields[idx] = cf.copy(value = it) },
                    label = { Text("Value") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mask as secret", style = MaterialTheme.typography.bodySmall, color = K.dim, modifier = Modifier.weight(1f))
                    Switch(checked = cf.secret, onCheckedChange = { customFields[idx] = cf.copy(secret = it) })
                }
            }
        }

        // Tags
        OutlinedTextField(
            value = tagsText,
            onValueChange = { tagsText = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Tags (comma separated)") },
            placeholder = { Text("e.g., personal, banking, work, tax") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
        )
    }
}
