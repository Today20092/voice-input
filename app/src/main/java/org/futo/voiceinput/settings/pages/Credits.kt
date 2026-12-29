package org.futo.voiceinput.settings.pages

import org.futo.voiceinput.openURI
import androidx.activity.compose.BackHandler
import android.text.TextUtils
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.futo.voiceinput.BuildConfig
import org.futo.voiceinput.R
import org.futo.voiceinput.settings.CardSurface
import org.futo.voiceinput.settings.ConditionalUpdate
import org.futo.voiceinput.settings.IS_ALREADY_PAID
import org.futo.voiceinput.settings.NavigationItem
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.ScrollableList
import org.futo.voiceinput.settings.SettingsCard
import org.futo.voiceinput.settings.SettingsDestination
import org.futo.voiceinput.settings.SettingsSeparator
import org.futo.voiceinput.settings.cardColor
import org.futo.voiceinput.settings.useDataStore
import org.futo.voiceinput.theme.Typography


@Composable
fun CreditItem(name: String, thanksFor: String, link: String, license: String, copyright: String) {
    val uriHandler = LocalUriHandler.current

    CardSurface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        ClickableText(text = buildAnnotatedString {
            val fullString =
                "$name - $thanksFor\n$license - $copyright"

            addStyle(
                style = SpanStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = Typography.bodyMedium.fontSize,
                    fontWeight = Typography.bodyMedium.fontWeight
                ),
                start = 0,
                end = fullString.length
            )


            val start = fullString.indexOf(name)
            val end = start + name.length

            addStyle(
                style = SpanStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = Typography.titleSmall.fontSize,
                    fontWeight = Typography.titleSmall.fontWeight,
                    textDecoration = TextDecoration.Underline
                ),
                start = start,
                end = end
            )
            addStringAnnotation(
                tag = "URL",
                annotation = link,
                start = start,
                end = end
            )

            append(fullString)
        }, onClick = {
            uriHandler.openUri(link)
        }, modifier = Modifier.padding(16.dp), style = Typography.bodyLarge)
    }
}

@Composable
@Preview
fun CreditsScreen(openDependencies: () -> Unit = {}, navController: NavHostController = rememberNavController()) {
    ScrollableList {
        ScreenTitle(title = stringResource(R.string.about), showBack = true, navController = navController)

        SettingsCard {
            Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), style = Typography.titleSmall,
                modifier = Modifier.padding(16.dp))
            ConditionalUpdate()
            UnpaidNoticeCondition(showOnlyIfReminder = true) {
                NavigationItem(
                    title = stringResource(R.string.payment),
                    navigate = { navController.navigate(SettingsDestination.PleasePay.route) }
                )
            }
            NavigationItem(title = stringResource(R.string.view_other_dependencies), navigate = openDependencies)
        }
        if (useDataStore(IS_ALREADY_PAID).value) {
            Text(
                stringResource(R.string.thank_you_for_using_the_paid_version_of_futo_voice_input),
                style = Typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }

        SettingsSeparator(stringResource(R.string.credits))

        CreditItem(
            name = "OpenAI Whisper",
            thanksFor = stringResource(R.string.thanks_for_the_voice_recognition_model),
            link = "https://github.com/openai/whisper",
            license = "MIT",
            copyright = "Copyright (c) 2022 OpenAI"
        )

        CreditItem(
            name = "NVIDIA Nemotron/Parakeet",
            thanksFor = stringResource(R.string.thanks_for_the_voice_recognition_model),
            link = "https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b",
            license = "OpenMDW-1.1 (Nemotron 3.5); NVIDIA Open Model License (Nemotron English, Parakeet Unified); CC BY 4.0 (Parakeet TDT)",
            copyright = "Copyright (c) 2026 NVIDIA"
        )

        CreditItem(
            name = "whisper.cpp & ggml",
            thanksFor = stringResource(R.string.thanks_for_the_machine_learning_inference_library),
            link = "https://github.com/ggerganov/whisper.cpp",
            license = "MIT",
            copyright = "Copyright (c) 2023 Georgi Gerganov"
        )

        CreditItem(
            name = "Harper 2.11.0",
            thanksFor = "Offline English punctuation and capitalization rules",
            link = "https://github.com/Automattic/harper/tree/v2.11.0",
            license = "Apache-2.0; dependency notices bundled in HARPER-NOTICES.txt",
            copyright = "Harper contributors and Automattic"
        )

        CreditItem(
            name = "Moonshine Voice 0.0.68",
            thanksFor = "English speech recognition; complete license bundled in MOONSHINE-LICENSE.txt",
            link = "https://github.com/moonshine-ai/moonshine/blob/0a99f2e31e6e2913c4c61e4c62f85ce57404ba60/LICENSE",
            license = "MIT (Section 1: runtime and English models)",
            copyright = "Copyright (c) 2025 Useful Sensors, Inc. (dba Moonshine AI)"
        )

        CreditItem(
            name = "ONNX Runtime 1.23.0",
            thanksFor = "Moonshine runtime with KleidiAI disabled; license and third-party notices bundled as ONNX-RUNTIME-*.txt",
            link = "https://github.com/microsoft/onnxruntime/blob/be835efc56aca19b8e810538ec93c8e150e0fc61/ThirdPartyNotices.txt",
            license = "MIT and included dependency licenses",
            copyright = "Microsoft Corporation and ONNX Runtime contributors"
        )

        CreditItem(
            name = "Moondream Parakeet Redux",
            thanksFor = "Optional packed ternary speech recognition, derived from NVIDIA Parakeet TDT 0.6B V3",
            link = "https://huggingface.co/moondream/parakeet-redux",
            license = "CC BY 4.0; converted GGUF by mudler/parakeet.cpp",
            copyright = "Moondream and NVIDIA"
        )

        CreditItem(
            name = "parakeet.cpp",
            thanksFor = "Redux CPU runtime; native notices bundled in REDUX-NOTICES.txt",
            link = "https://github.com/mudler/parakeet.cpp",
            license = "MIT",
            copyright = "Copyright (c) 2026 the parakeet.cpp authors"
        )

        CreditItem(
            name = "Fermion Research Phonon 2",
            thanksFor = "Optional English recognition; repackaged weights and native notices in PHONON-NOTICES.txt",
            link = "https://www.fermionresearch.com/models/phonon-2/",
            license = "CC BY 4.0; phonon-2-c runtime MIT",
            copyright = "Fermion Research, NVIDIA and phonon-2-c contributors"
        )

        CreditItem(
            name = "Cactus Whistle",
            thanksFor = "Optional multilingual recognition; notices in WHISTLE-NOTICES.txt",
            link = "https://huggingface.co/Cactus-Compute/whistle",
            license = "Apache 2.0",
            copyright = "Cactus Compute"
        )

        CreditItem(
            name = "Cohere Transcribe 2.0 Nano",
            thanksFor = "Optional multilingual recognition; notices in COHERE-NANO-NOTICES.txt",
            link = "https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano",
            license = "Apache 2.0; GGUF conversion by handy-computer",
            copyright = "Cohere Labs"
        )

        CreditItem(
            name = "transcribe.cpp 0.6.0",
            thanksFor = "Cohere Nano CPU runtime, with ggml; notices in COHERE-NANO-NOTICES.txt",
            link = "https://github.com/handy-computer/transcribe.cpp",
            license = "MIT",
            copyright = "Copyright (c) 2026 The transcribe.cpp authors"
        )

        CreditItem(
            name = "TinyASR",
            thanksFor = "Optional small multilingual recognition; notices in TINYASR-NOTICES.txt",
            link = "https://github.com/dkaraush/tinyasr",
            license = "Apache 2.0; Silero VAD MIT; training data mainly YODAS (CC BY 3.0)",
            copyright = "TinyASR authors, Telegram Messenger and Silero Team"
        )

        CreditItem(
            name = "TensorFlow Lite",
            thanksFor = stringResource(R.string.thanks_for_the_machine_learning_inference_library),
            link = "https://mvnrepository.com/artifact/org.tensorflow/tensorflow-lite",
            license = "Apache-2.0",
            copyright = "Copyright (c) 2023 TensorFlow Authors"
        )

        CreditItem(
            name = "PocketFFT",
            thanksFor = stringResource(R.string.thanks_for_the_fft_library_used_to_convert_audio_to_model_input),
            link = "https://gitlab.mpcdf.mpg.de/mtr/pocketfft/-/blob/master/LICENSE.md",
            license = "BSD-3-Clause",
            copyright = "Copyright (c) 2010-2019 Max-Planck-Society"
        )

        CreditItem(
            name = "WebRTC",
            thanksFor = stringResource(R.string.thanks_for_the_voice_activity_detection_to_stop_recognition_on_silence),
            link = "https://webrtc.org/",
            license = "BSD-3-Clause",
            copyright = "Copyright (c) 2011, The WebRTC project authors"
        )

        CreditItem(
            name = "android-vad",
            thanksFor = stringResource(R.string.thanks_for_the_android_bindings_to_webrtc_voice_activity_detection),
            link = "https://github.com/gkonovalov/android-vad",
            license = "MIT",
            copyright = "Copyright (c) 2023 Georgiy Konovalov"
        )

        CreditItem(
            name = "OkHttp",
            thanksFor = stringResource(R.string.thanks_for_the_http_client_used_for_downloading_models),
            link = "https://square.github.io/okhttp/",
            license = "Apache-2.0",
            copyright = "Copyright (c) 2023 Square, Inc"
        )

        CreditItem(
            name = "Plus Jakarta Sans",
            thanksFor = "The app's typeface; license bundled in PLUS-JAKARTA-SANS-OFL.txt",
            link = "https://github.com/tokotype/PlusJakartaSans",
            license = "SIL Open Font License 1.1",
            copyright = "Copyright 2020 The Plus Jakarta Sans Project Authors"
        )

        CreditItem(
            name = "Phosphor Icons",
            thanksFor = stringResource(R.string.thanks_for_icon) + "; license bundled in PHOSPHOR-LICENSE.txt",
            link = "https://github.com/phosphor-icons/core",
            license = "MIT",
            copyright = "Copyright (c) 2020 Phosphor Icons"
        )

        CreditItem(
            name = "Feather Icons",
            thanksFor = stringResource(R.string.thanks_for_icon),
            link = "https://github.com/feathericons/feather",
            license = "MIT",
            copyright = "Copyright (c) 2013-2017 Cole Bemis"
        )

        Text(
            stringResource(R.string.name_legal),
            style = Typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
        )
    }
}


@Composable
@Preview
fun DependenciesScreen(navController: NavHostController = rememberNavController()) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    // A notice file inside the app, opened from the list.
    var notice by remember { mutableStateOf<String?>(null) }
    // The build tool writes the list in plain white, so the theme's colours and card shape go on top.
    val page = remember(colors, notice) {
        fun css(color: Color) = "#%06X".format(color.toArgb() and 0xFFFFFF)
        fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }
        val style = """<style>
            * { background-color: transparent; color: ${css(colors.onSurface)}; font-family: sans-serif; }
            html, body { background-color: ${css(colors.background)}; }
            body { padding: 0 12px 24px; }
            .container { padding: 0; }
            pre { white-space: pre-wrap; overflow-wrap: anywhere; font-size: 14px; }
            .card { background-color: ${css(cardColor(colors))}; box-shadow: none; border-radius: 22px; padding: 12px; margin: 0 0 12px; }
            p.name { font-weight: 600; }
            p.copyright, li.license { color: ${css(colors.onSurfaceVariant)}; }
            a { color: ${css(colors.primary)}; }
            </style></head>"""
        notice?.let { "<html><head><meta name='viewport' content='width=device-width'>$style<body><pre>${TextUtils.htmlEncode(asset(it))}</pre></body></html>" }
            ?: asset("license-list.html").replaceFirst("</head>", style)
    }
    BackHandler(notice != null) { notice = null }
    Column {
        ScreenTitle(title = stringResource(id = R.string.dependencies), showBack = true,
            onBack = { if (notice != null) notice = null else navController.navigateUp() })
        AndroidView(factory = {
            WebView(it).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )

                // Notices inside the app open here. Other links open in the browser.
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (request.url.scheme == "file") notice = request.url.lastPathSegment
                        else view.context.openURI(request.url.toString())
                        return true
                    }
                }
            }
        }, update = {
            it.setBackgroundColor(colors.background.toArgb())
            it.loadDataWithBaseURL("file:///android_asset/", page, "text/html", "utf-8", null)
        })
    }
}
