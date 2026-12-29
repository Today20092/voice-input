package org.futo.voiceinput.settings.pages

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavOptions
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlin.math.absoluteValue
import kotlinx.coroutines.launch
import org.futo.voiceinput.BuildConfig
import org.futo.voiceinput.R
import org.futo.voiceinput.payments.BillingManager
import org.futo.voiceinput.settings.BodyText
import org.futo.voiceinput.settings.CardHeading
import org.futo.voiceinput.settings.CardSurface
import org.futo.voiceinput.settings.ContentCard
import org.futo.voiceinput.settings.FORCE_SHOW_NOTICE
import org.futo.voiceinput.settings.HAS_SEEN_PAID_NOTICE
import org.futo.voiceinput.settings.IS_ALREADY_PAID
import org.futo.voiceinput.settings.IS_PAYMENT_PENDING
import org.futo.voiceinput.settings.InnerShape
import org.futo.voiceinput.settings.MessagePage
import org.futo.voiceinput.settings.MessageText
import org.futo.voiceinput.settings.NOTICE_REMINDER_TIME
import org.futo.voiceinput.settings.PaymentActivity
import org.futo.voiceinput.settings.PrimaryButton
import org.futo.voiceinput.settings.RowIcon
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.ScrollableList
import org.futo.voiceinput.settings.SecondaryButton
import org.futo.voiceinput.settings.SettingsViewModel
import org.futo.voiceinput.settings.setSetting
import org.futo.voiceinput.settings.useDataStore
import org.futo.voiceinput.settings.useNumberOfDaysInstalled
import org.futo.voiceinput.startAppActivity


/** A point with its icon, a bold title and one line of text. */
@Composable
private fun IconText(icon: Painter, title: String, body: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        RowIcon(icon)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            BodyText(body)
        }
    }
}


@Composable
fun PaymentText(verbose: Boolean) {
    val numDaysInstalled = useNumberOfDaysInstalled()

    // Doesn't make sense to say "You've been using for ... days" if it's less than seven days
    if(numDaysInstalled.value >= 7) {
        BodyText(stringResource(R.string.payment_text_1, numDaysInstalled.value))
    } else {
        BodyText(stringResource(R.string.payment_text_1_alt))
    }

    if(verbose) {
        IconText(
            icon = painterResource(id = R.drawable.activity),
            title = stringResource(R.string.sustainable_development_title),
            body = stringResource(R.string.sustainable_development_body)
        )

        IconText(
            icon = painterResource(id = R.drawable.unlock),
            title = stringResource(R.string.commitment_to_privacy_title),
            body = stringResource(R.string.commitment_to_privacy_body)
        )

        BodyText(stringResource(R.string.payment_dev_notice))
    } else {
        BodyText(stringResource(R.string.payment_text_2))
    }
}

suspend fun pushNoticeReminderTime(context: Context, days: Float) {
    // If the user types in a crazy high number, the long can't store such a large value and it won't suppress the reminder
    // 21x the age of the universe ought to be enough for a payment notice reminder
    // Also take the absolute value in the case of a negative number
    val clampedDays = if (days.absoluteValue >= 1.06751991E14f) {
        1.06751991E14f
    } else {
        days.absoluteValue
    }

    context.setSetting(NOTICE_REMINDER_TIME,
        System.currentTimeMillis() / 1000L + (clampedDays * 60.0 * 60.0 * 24.0).toLong())
}

const val TRIAL_PERIOD_DAYS = 30

@Composable
fun UnpaidNoticeCondition(
    force: Boolean = LocalInspectionMode.current,
    showOnlyIfReminder: Boolean = false,
    inner: @Composable () -> Unit
) {
    val numDaysInstalled = useNumberOfDaysInstalled()
    val forceShowNotice = useDataStore(FORCE_SHOW_NOTICE)
    val isAlreadyPaid = useDataStore(IS_ALREADY_PAID)
    val pushReminderTime = useDataStore(NOTICE_REMINDER_TIME)
    val currentTime = System.currentTimeMillis() / 1000L

    val reminderTimeIsUp = (currentTime >= pushReminderTime.value)

    val displayCondition = if(showOnlyIfReminder) {
        // Either the reminder time is not up, or we're not past the trial period
        (!isAlreadyPaid.value) && ((!reminderTimeIsUp) || (!forceShowNotice.value && numDaysInstalled.value < TRIAL_PERIOD_DAYS))
    } else {
        // The trial period time is over
        (forceShowNotice.value || (numDaysInstalled.value >= TRIAL_PERIOD_DAYS))
                // and the current time is past the reminder time
                && reminderTimeIsUp
                // and we have not already paid
                && (!isAlreadyPaid.value)
    }
    if (force || displayCondition) {
        inner()
    }
}

@Composable
@Preview
fun ConditionalUnpaidNoticeInVoiceInputWindow(onClose: (() -> Unit)? = null) {
    val context = LocalContext.current

    UnpaidNoticeCondition {
        TextButton(onClick = {
            context.startAppActivity(PaymentActivity::class.java)
            if (onClose != null) onClose()
        }) {
            Text(stringResource(R.string.unpaid_indicator), color = MaterialTheme.colorScheme.onSurface)
        }
    }
}


@Composable
@Preview
fun UnpaidNotice(onPay: () -> Unit = { }) {
    ContentCard {
        CardHeading(stringResource(R.string.unpaid_futo_voice_input))
        PaymentText(false)
        PrimaryButton(stringResource(R.string.pay_now), onPay)
        SecondaryButton(stringResource(R.string.i_already_paid), onPay)
    }
}


@Composable
@Preview
fun ConditionalUnpaidNoticeWithNav(navController: NavController = rememberNavController()) {
    UnpaidNoticeCondition { UnpaidNotice(onPay = { navController.navigate("pleasePay") }) }
}

@Composable
@Preview
fun PaymentThankYouScreen(onExit: () -> Unit = { }) {
    val hasSeenPaidNotice = useDataStore(HAS_SEEN_PAID_NOTICE)
    val isPending = useDataStore(IS_PAYMENT_PENDING)

    MessagePage(
        painterResource(if (isPending.value) R.drawable.ph_history else R.drawable.ph_check),
        stringResource(if (isPending.value) R.string.payment_pending else R.string.thank_you)
    ) {
        MessageText(stringResource(R.string.thank_you_for_purchasing_voice_input))
        if (isPending.value) MessageText(stringResource(R.string.payment_pending_body))
        MessageText(stringResource(R.string.purchase_will_help_body))
        PrimaryButton(stringResource(R.string.continue_), {
            hasSeenPaidNotice.setValue(true)
            onExit()
        })
    }
}

@Composable
@Preview
fun PaymentFailedScreen(onExit: () -> Unit = { }) {
    val hasSeenPaidNotice = useDataStore(HAS_SEEN_PAID_NOTICE.key, default = true)

    val context = LocalContext.current

    val coroutineScope = rememberCoroutineScope()
    MessagePage(painterResource(R.drawable.ph_warning), stringResource(R.string.payment_error)) {
        @Suppress("KotlinConstantConditions")
        MessageText(stringResource(when (BuildConfig.FLAVOR) {
            "fDroid", "dev", "standalone" -> R.string.payment_failed_body_ex
            else -> R.string.payment_failed_body
        }))
        CardSurface(Modifier.fillMaxWidth()) { ShareFeedbackOption(title = stringResource(R.string.contact_support)) }
        PrimaryButton(stringResource(R.string.continue_), {
            // It would be rude to immediately annoy the user again about paying, so delay the notice forever
            coroutineScope.launch { pushNoticeReminderTime(context, Float.MAX_VALUE) }
            hasSeenPaidNotice.setValue(false)
            onExit()
        })
    }
}

@Composable
fun PaymentScreen(
    settingsViewModel: SettingsViewModel = viewModel(),
    navController: NavHostController = rememberNavController(),
    onExit: () -> Unit = { },
    billing: BillingManager
) {
    val isAlreadyPaid = useDataStore(IS_ALREADY_PAID)
    val pushReminderTime = useDataStore(NOTICE_REMINDER_TIME)
    val numDaysInstalled = useNumberOfDaysInstalled()
    val forceShowNotice = useDataStore(FORCE_SHOW_NOTICE)
    val currentTime = System.currentTimeMillis() / 1000L

    val reminderTimeIsUp = (currentTime >= pushReminderTime.value) && ((numDaysInstalled.value >= TRIAL_PERIOD_DAYS) || forceShowNotice.value)

    val onAlreadyPaid = {
        isAlreadyPaid.setValue(true)
    }

    LaunchedEffect(Unit) {
        billing.checkAlreadyOwnsProduct()
    }

    ScrollableList {
        ScreenTitle(stringResource(R.string.payment_title), showBack = true, navController = navController)


        ContentCard {
            CardHeading(stringResource(R.string.pay_for_futo_voice_input))
            PaymentText(true)
            billing.getBillings().forEach {
                val name = it.getName()
                PrimaryButton(if (name.isEmpty()) stringResource(R.string.pay) else stringResource(R.string.pay_via_x, name),
                    { it.launchBillingFlow() })
            }
        }

        ContentCard {
            CardHeading(stringResource(R.string.already_paid_title))
            BodyText(stringResource(R.string.already_paid_body))
            // Two taps, so that nobody hides the payment page by accident.
            var taps by remember { mutableStateOf(0) }
            SecondaryButton(stringResource(if (taps == 0) R.string.i_already_paid else R.string.i_already_paid_2), {
                taps += 1
                if (taps == 2) onAlreadyPaid()
            })
        }

        val context = LocalContext.current
        if (reminderTimeIsUp) ContentCard {
            CardHeading(stringResource(R.string.remind_later))
            BodyText(stringResource(R.string.remind_later_body))
            var days by remember { mutableStateOf("5") }
            val coroutineScope = rememberCoroutineScope()
            OutlinedTextField(days, { days = it }, Modifier.fillMaxWidth(), singleLine = true, shape = InnerShape,
                label = { Text(stringResource(R.string.remind_days)) }, isError = days.toFloatOrNull() == null,
                keyboardOptions = KeyboardOptions.Default.copy(keyboardType = KeyboardType.Number))
            SecondaryButton(stringResource(R.string.remind_later), {
                coroutineScope.launch { days.toFloatOrNull()?.let { pushNoticeReminderTime(context, it) } }
                onExit()
            }, enabled = days.toFloatOrNull() != null)
        }
    }
}


@Composable
fun PaymentScreenSwitch(
    settingsViewModel: SettingsViewModel = viewModel(),
    navController: NavHostController = rememberNavController(),
    onExit: () -> Unit = { },
    billing: BillingManager,
    startDestination: String = "pleasePay"
) {
    val isAlreadyPaid = useDataStore(IS_ALREADY_PAID)
    val hasSeenNotice = useDataStore(HAS_SEEN_PAID_NOTICE)
    val paymentDest = if (!isAlreadyPaid.value && hasSeenNotice.value) {
        "error"
    } else if (isAlreadyPaid.value && !hasSeenNotice.value) {
        "paid"
    } else {
        "pleasePay"
    }

    LaunchedEffect(paymentDest) {
        if (paymentDest != "pleasePay") {
            navController.navigate(
                paymentDest,
                NavOptions.Builder().setLaunchSingleTop(true).build()
            )
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        composable("pleasePay") {
            PaymentScreen(settingsViewModel, navController, onExit, billing)
        }

        composable("paid") {
            PaymentThankYouScreen(onExit)
        }

        composable("error") {
            PaymentFailedScreen(onExit)
        }
    }
}
