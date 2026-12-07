package app.kosh.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Shown once, before any permission is asked for. It says in plain words what the app reads, what it
 * leaves alone and where the data stays, so that the Android permission prompt that follows is an
 * informed choice. Each access can be declined and the app still works by hand.
 */
@Composable
fun OnboardingScreen(
    smsOn: Boolean,
    notifOn: Boolean,
    onAllowSms: () -> Unit,
    onNotifSettings: () -> Unit,
    onDone: () -> Unit,
) {
    var step by remember { mutableIntStateOf(0) }
    val last = 3
    BackHandler(enabled = step > 0) { step-- }

    Column(
        Modifier.fillMaxSize().background(K.bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 18.dp),
    ) {
        // Progress dots
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            repeat(last + 1) { i ->
                val dotWidth by animateDpAsState(if (i == step) 22.dp else 6.dp, tween(240), label = "dotW")
                val dotColor by animateColorAsState(if (i <= step) K.accent else K.line, tween(240), label = "dotC")
                Box(
                    Modifier.padding(horizontal = 4.dp).height(6.dp).width(dotWidth)
                        .clip(CircleShape).background(dotColor)
                )
            }
        }
        Spacer(Modifier.height(22.dp))

        AnimatedContent(
            targetState = step,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                val forward = targetState > initialState
                val offset = { full: Int -> if (forward) full / 4 else -full / 4 }
                (slideInHorizontally(tween(240), offset) + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(200)) { full -> if (forward) -full / 4 else full / 4 } + fadeOut(tween(160)))
            },
            label = "onboardingStep",
        ) { currentStep ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (currentStep) {
                0 -> {
                    Text("Welcome to Kosh", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Kosh keeps track of what you spend, what you earn and what you are worth. It does most of the work itself by reading the transaction alerts your bank already sends you.",
                        color = K.dim, style = MaterialTheme.typography.bodyLarge,
                    )
                    Panel {
                        Point(true, "No account and no sign-up")
                        Point(true, "Nothing leaves your phone: Kosh does not ask for internet access, so it has no way to send your data anywhere")
                        Point(true, "No ads, no tracking, no analytics")
                        Point(true, "You can use it entirely by hand if you prefer", lastOne = true)
                    }
                    Text("The next two screens explain the two kinds of access Kosh can use, before your phone asks you about them.", color = K.dim)
                }
                1 -> {
                    Text("Reading bank SMS", style = MaterialTheme.typography.headlineMedium)
                    Text("This is how Kosh logs your spending automatically. Here is exactly what it does with your messages.", color = K.dim, style = MaterialTheme.typography.bodyLarge)
                    Panel {
                        Label("What Kosh reads", color = K.pos)
                        Spacer(Modifier.height(10.dp))
                        Point(true, "Transaction alerts from banks and card issuers (senders such as VM-HDFCBK, never ordinary phone numbers)")
                        Point(true, "From each alert: the amount, whether money went out or came in, the merchant, the last digits of the account or card, the bank's reference number and any balance quoted")
                        Point(true, "The alert's text is kept with the transaction so you can check it", lastOne = true)
                    }
                    Panel {
                        Label("What Kosh does not do", color = K.neg)
                        Spacer(Modifier.height(10.dp))
                        Point(false, "It does not read or store personal messages")
                        Point(false, "It does not store one-time passwords (OTPs), and it never uses them")
                        Point(false, "It does not keep promotions, reminders or payment requests")
                        Point(false, "It does not send, upload, share or sell anything. It cannot: it has no internet access", lastOne = true)
                    }
                    if (smsOn) Text("SMS access is on.", color = K.pos, fontWeight = FontWeight.SemiBold)
                }
                2 -> {
                    Text("Alerts from e-mail and apps", style = MaterialTheme.typography.headlineMedium)
                    Text("Optional. Some banks send alerts by e-mail or through their own app instead of SMS. With notification access, Kosh can pick those up too.", color = K.dim, style = MaterialTheme.typography.bodyLarge)
                    Panel {
                        Label("What Kosh reads", color = K.pos)
                        Spacer(Modifier.height(10.dp))
                        Point(true, "The text of a notification, only to check whether it is a bank transaction alert")
                        Point(true, "If it is one, the same details as from an SMS: amount, merchant, account digits, reference", lastOne = true)
                    }
                    Panel {
                        Label("What Kosh does not do", color = K.neg)
                        Spacer(Modifier.height(10.dp))
                        Point(false, "It does not keep any other notification: chats, e-mails, calls and everything else are looked at and dropped on the spot")
                        Point(false, "It does not open your mailbox or sign in to anything")
                        Point(false, "It does not dismiss, reply to or change your notifications", lastOne = true)
                    }
                    Text(
                        if (notifOn) "Notification access is on." else "Android grants this on a settings page rather than with a pop-up. You can also turn it on later.",
                        color = if (notifOn) K.pos else K.dim, fontWeight = if (notifOn) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
                else -> {
                    Text("You're set", style = MaterialTheme.typography.headlineMedium)
                    Text("Here is where things stand. Everything can be changed at any time under Settings.", color = K.dim, style = MaterialTheme.typography.bodyLarge)
                    Panel {
                        Point(smsOn, if (smsOn) "Bank SMS: on. The last three months are being read now." else "Bank SMS: off. You can add transactions by hand, or turn it on in Settings.")
                        Point(notifOn, if (notifOn) "E-mail and app alerts: on" else "E-mail and app alerts: off", lastOne = true)
                    }
                    Panel {
                        Label("Good first steps")
                        Spacer(Modifier.height(10.dp))
                        Point(true, "Check the Review inbox and confirm what was captured")
                        Point(true, "On the Wealth tab, name your accounts and add investments and loans")
                        Point(true, "Set monthly budgets under Insights", lastOne = true)
                    }
                    Text("To stop Kosh reading messages later, switch the permission off in your phone's settings, or use Settings → Erase everything to remove all data.", color = K.dim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        }

        Spacer(Modifier.height(14.dp))
        when (step) {
            1 -> {
                if (!smsOn) {
                    PrimaryButton("Allow SMS access", onClick = onAllowSms)
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { step++ }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Not now") }
                } else PrimaryButton("Continue", onClick = { step++ })
            }
            2 -> {
                if (!notifOn) {
                    PrimaryButton("Open settings to allow", onClick = onNotifSettings)
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { step++ }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Skip") }
                } else PrimaryButton("Continue", onClick = { step++ })
            }
            last -> PrimaryButton("Start using Kosh", onClick = onDone)
            else -> PrimaryButton("Continue", onClick = { step++ })
        }
        if (step in 1 until last) {
            TextButton(onClick = { step-- }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Back", color = K.dim) }
        }
    }
}

@Composable
private fun Point(yes: Boolean, text: String, lastOne: Boolean = false) {
    Row(Modifier.padding(bottom = if (lastOne) 0.dp else 12.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.padding(top = 2.dp).size(20.dp).clip(RoundedCornerShape(6.dp)).background((if (yes) K.pos else K.neg).copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (yes) Icons.Rounded.Check else Icons.Rounded.Close, null, tint = if (yes) K.pos else K.neg, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
