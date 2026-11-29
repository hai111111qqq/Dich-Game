package com.example.gametranslator

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

/** Dịch offline Trung -> Việt bằng ML Kit. Model tải 1 lần rồi dùng không cần mạng. */
object TranslateEngine {

    val translator: Translator by lazy {
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.CHINESE)
                .setTargetLanguage(TranslateLanguage.VIETNAMESE)
                .build()
        )
    }

    fun downloadModel(): Task<Void> =
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
}
