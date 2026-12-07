package app.kosh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kosh.data.AppData
import app.kosh.data.MerchantRule
import app.kosh.data.Repo
import app.kosh.data.cleanTags

/** Manage auto-categorisation rules learned from past corrections, or create new ones proactively. */
@Composable
fun RulesScreen(
    data: AppData,
    onBack: () -> Unit,
    onDelete: (MerchantRule) -> Unit,
    run: (suspend Repo.() -> Unit) -> Unit,
) {
    var editing by remember { mutableStateOf<MerchantRule?>(null) }
    var adding by remember { mutableStateOf(false) }

    val payeeRules = remember(data.rules) { data.rules.filter { !it.merchant.startsWith("src:") } }
    val issuerRules = remember(data.rules) { data.rules.filter { it.merchant.startsWith("src:") } }

    Column(Modifier.fillMaxSize().background(K.bg)) {
        TopBar("Auto-categorisation rules", onBack) { TextButton(onClick = { adding = true }) { Text("+ New") } }
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            item {
                Text(
                    "Kosh remembers your category, name, account and tags whenever you correct a bank alert. Tap any rule to adjust or remove it.",
                    color = K.dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )
            }
            if (payeeRules.isEmpty() && issuerRules.isEmpty()) {
                item { Panel { EmptyNote("No learned rules yet. Correct a captured alert in Review, or tap + New to add a rule.") } }
            }
            if (payeeRules.isNotEmpty()) {
                item { SectionHeader("Merchant rules · ${payeeRules.size}") }
                items(payeeRules, key = { it.merchant }) { r ->
                    Panel(onClick = { editing = r }, padding = 14.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            EmojiBadge(if (r.category.isNotBlank()) data.emoji(r.category) else "🔖", 38.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                val title = if (!r.rename.isNullOrBlank()) "${r.merchant} → ${r.rename}" else r.merchant
                                Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = listOfNotNull(
                                    r.category.takeIf { it.isNotBlank() },
                                    r.accountId?.let { data.accountMap[it]?.name },
                                    r.tags?.split(',')?.filter { it.isNotBlank() }?.joinToString(" ") { "#$it" }?.ifEmpty { null },
                                ).joinToString(" · ")
                                if (sub.isNotEmpty()) {
                                    Text(sub, color = K.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
            if (issuerRules.isNotEmpty()) {
                item { SectionHeader("Default issuer accounts") }
                items(issuerRules, key = { it.merchant }) { r ->
                    val issuer = r.merchant.removePrefix("src:").replaceFirstChar { it.uppercase() }
                    val accName = r.accountId?.let { data.accountMap[it]?.name } ?: "None"
                    Panel(onClick = { editing = r }, padding = 14.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            EmojiBadge("🏦", 38.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(issuer, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("Alerts with no digits → $accName", color = K.dim, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }

    if (adding || editing != null) {
        RuleSheet(editing, data, { adding = false; editing = null }, onDelete, run)
    }
}

@Composable
private fun RuleSheet(
    r: MerchantRule?,
    data: AppData,
    close: () -> Unit,
    onDelete: (MerchantRule) -> Unit,
    run: (suspend Repo.() -> Unit) -> Unit,
) {
    val isIssuer = r?.merchant?.startsWith("src:") == true
    var merchant by remember { mutableStateOf(r?.merchant ?: "") }
    var category by remember { mutableStateOf(r?.category ?: "") }
    var rename by remember { mutableStateOf(r?.rename ?: "") }
    var accountId by remember { mutableStateOf(r?.accountId) }
    var tags by remember { mutableStateOf(r?.tags?.replace(",", ", ") ?: "") }
    val allCategories = data.expenseCategories + data.incomeCategories

    Sheet(
        title = if (r == null) "New rule" else if (isIssuer) "Issuer default" else "Edit rule",
        onDismiss = close,
        headerAction = if (r != null) {
            { DangerText("Delete", { onDelete(r); close() }) }
        } else null,
        footer = {
            PrimaryButton(
                "Save",
                enabled = merchant.trim().isNotEmpty() && (isIssuer || category.isNotBlank() || rename.isNotBlank() || accountId != null || tags.isNotBlank()),
                onClick = {
                    val key = if (isIssuer) r!!.merchant else merchant.trim().lowercase()
                    val saved = MerchantRule(
                        merchant = key,
                        category = if (isIssuer) "" else category,
                        rename = if (isIssuer) null else rename.trim().ifBlank { null },
                        accountId = accountId,
                        tags = if (isIssuer) null else cleanTags(tags),
                    )
                    run {
                        dao.put(saved)
                        refreshPending()
                    }
                    close()
                },
            )
        },
    ) {
        if (!isIssuer) {
            if (r == null) {
                Field("Merchant name from alert (e.g. swiggy)", merchant, { merchant = it })
            } else {
                Label("Matches alerts for")
                Text(r.merchant, style = MaterialTheme.typography.titleMedium)
            }
            Field("Rename to (optional)", rename, { rename = it })
            Label("Category")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                allCategories.forEach { c ->
                    Chip("${c.emoji} ${c.name}", category == c.name, { category = if (category == c.name) "" else c.name })
                }
            }
            Field("Auto-apply tags (optional)", tags, { tags = it })
        } else {
            Text(
                "Alerts from ${r!!.merchant.removePrefix("src:").replaceFirstChar { it.uppercase() }} that don't quote account digits will be linked to this account.",
                color = K.dim, style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (data.accounts.isNotEmpty()) {
            Label("Default account (when alert omits digits)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                data.accounts.forEach { a ->
                    Chip(a.name, accountId == a.id, { accountId = if (accountId == a.id) null else a.id })
                }
            }
        }
    }
}
