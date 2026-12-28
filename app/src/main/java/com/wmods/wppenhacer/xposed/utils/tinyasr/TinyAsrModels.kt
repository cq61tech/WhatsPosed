package com.wmods.wppenhacer.xposed.utils.tinyasr

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPInputStream

/** A model file, published gzipped; [downloadSize] and [sha256] are those of the .gz file. */
class TinyAsrFile(val name: String, val downloadSize: Long, val sha256: String)

/** The recognition models of tinyasr and the languages (its own codes) each one knows. */
object TinyAsrModels {

    class Model(val file: TinyAsrFile, val languages: List<String>)

    // The models of the commit vendored in app/src/main/cpp/tinyasr: other versions may use another format
    private const val BASE_URL =
        "https://raw.githubusercontent.com/dkaraush/tinyasr/39021c5372df3d311c9968583c60331e03ab097b/models/"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000

    val voiceDetector =
        TinyAsrFile("silero_vad.onnx", 1936861, "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13")
    val languageDetector =
        TinyAsrFile("tinylid.bin", 3878012, "3c5a84e8ef21c8245f07a9fe1f3ea2c0bf1366b2a2db7ecc26668d491ecf8e79")

    val models = listOf(
        Model(
            TinyAsrFile("en-es-it-pt.tzf", 32201841, "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"),
            listOf("en", "es", "it", "pt")
        ),
        Model(
            TinyAsrFile("en-ru-uk.tzf", 33400935, "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53"),
            listOf("en", "ru", "uk")
        ),
        Model(
            TinyAsrFile("fr-de.tzf", 32274593, "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226"),
            listOf("fr", "de")
        ),
        Model(
            TinyAsrFile("ar.tzf", 31288207, "5fe1ead077de58c3ad899b9ca8f25bf64797872ca8f8a380d41a8ed927e8cbb4"),
            listOf("ar")
        ),
        Model(
            TinyAsrFile("fa.tzf", 35815700, "aaec798b1752cac92070a21f76ade1eb5773d118990345006f92891978a81514"),
            listOf("fa")
        ),
        Model(
            TinyAsrFile("he.tzf", 37799563, "dcda824d137c690816796803af6dfccaab82beb3a1d9387e446803b12aa2d365"),
            listOf("he")
        ),
        Model(
            TinyAsrFile("tr-az.tzf", 31313514, "84120b4649fa4d0d44888ef149d03cac9e4cdfd895d3dd17739f07cc63c85f67"),
            listOf("tr", "az")
        ),
        Model(
            TinyAsrFile("id-ms.tzf", 31307751, "6182c427226c7ac59e92690fb86cde8414eba8ecb41af1d048bfb19d0e552756"),
            listOf("id", "ms")
        ),
        Model(
            TinyAsrFile("hi-mr-ur.tzf", 31845599, "5f537351717b1770462a9d5b5c073e02a8f861b7610afcf517f7b7127cff3840"),
            listOf("hi", "mr", "ur")
        ),
        Model(
            TinyAsrFile("zh.tzf", 37248441, "5c381dab6ed388ac485c957835e3fe0d67edaebf00c98163b0666dabab478eea"),
            listOf("zh-Hans", "zh-Hant")
        ),
        Model(
            TinyAsrFile("yue.tzf", 39728127, "8e7cce5aed5c546930259bb7f0eb5073b72194c2a403775b5b30e00c32fec29e"),
            listOf("yue")
        ),
        Model(
            TinyAsrFile("ja.tzf", 38764152, "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7"),
            listOf("ja")
        ),
        Model(
            TinyAsrFile("ko.tzf", 37771646, "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0"),
            listOf("ko")
        ),
        Model(
            TinyAsrFile("vi.tzf", 36794081, "3181dd5e2382c447fb09e204b90dd43f5cf93d44dab32ee20bb2b162cee139bb"),
            listOf("vi")
        ),
        Model(
            TinyAsrFile("th-lo.tzf", 36804890, "eb8454822468b5d6b84846cd51ad92b1714278d435cefb818f8b43de68916e5c"),
            listOf("th", "lo")
        ),
        Model(
            TinyAsrFile("en-km.tzf", 30127841, "3c967ecf85208ef859f8610084df306b844f01a82f072aeda1413f960774d590"),
            listOf("en", "km")
        ),
        Model(
            TinyAsrFile("my.tzf", 35838550, "d0deec7b8c745e5f66424c3b98e745d300b0c5f881372a040216dfcbdffda7ce"),
            listOf("my")
        ),
        Model(
            TinyAsrFile("pl-cs-sk.tzf", 31813790, "571550b959e5214de3d8426db75cf108eda63bb532795200c32f0838fbb91849"),
            listOf("pl", "cs", "sk")
        ),
        Model(
            TinyAsrFile("ro-sq.tzf", 36809390, "3ded1e7a2330cf38ebabbf1521d90f91ab6f3c32fbf01be009910fc190546d91"),
            listOf("ro", "sq")
        ),
        Model(
            TinyAsrFile("hu-fi-et.tzf", 37774766, "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353"),
            listOf("hu", "fi", "et")
        ),
        Model(
            TinyAsrFile("lt-lv.tzf", 36807639, "908d833e27a77289c20ff114b9567e45836d33eb7b79af037df649906b7d6991"),
            listOf("lt", "lv")
        ),
        Model(
            TinyAsrFile("el.tzf", 35845004, "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361"),
            listOf("el")
        ),
        Model(
            TinyAsrFile("be.tzf", 36771925, "550c75a2e67f7d9a8f9a294a30d174ea3d4e6823035ce7905581f034c406f744"),
            listOf("be")
        ),
        Model(
            TinyAsrFile("bg-sr-hr-bs-sl-mk.tzf", 36792926, "633afa5ce0d5f8395bf340c40d74135e8c688e9039d7a29b2f3793ceb1fe55a9"),
            listOf("bg", "sr", "sr_latn", "hr", "bs", "sl", "mk")
        ),
        Model(
            TinyAsrFile("nl-sv-no-da-is-af.tzf", 38278216, "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234"),
            listOf("nl", "sv", "no-Bokmål", "no-Nynorsk", "da", "is", "af")
        ),
        Model(
            TinyAsrFile("ka-hy.tzf", 36813389, "28977ea8f4dae34968e1bc8f717dc8c34773fdbad97e5991c4fa369e22e5d73b"),
            listOf("ka", "hy")
        ),
        Model(
            TinyAsrFile("kk-ky.tzf", 37766871, "8cebf29c2f128fbbeed46a93681f47303dc80d0418a723671ba56fe2c2da1f06"),
            listOf("kk", "ky")
        ),
        Model(
            TinyAsrFile("uz.tzf", 34192850, "525696fb30a35ca5adb5615faec55553f451b9c2aa5401b33fa15bec2ae833b6"),
            listOf("en", "uz-Latn", "uz-Cyrl")
        ),
        Model(
            TinyAsrFile("tg.tzf", 36742404, "33eaf337b15c98673606e8865be06aa5847c329aed16fd623ac80cdf46592785"),
            listOf("tg")
        ),
        Model(
            TinyAsrFile("tk.tzf", 36778359, "17c8a03f92f6a80f3d20536fea81b685b8fe801f7b2226c767cf0f27fb27c967"),
            listOf("tk")
        ),
        Model(
            TinyAsrFile("tt-ba.tzf", 37754690, "ef115fb5378a2dfed47504c39383fb64a57561fdc417044e1732a2959b7feb7c"),
            listOf("tt", "ba")
        ),
        Model(
            TinyAsrFile("mn.tzf", 36715471, "4ad0c074a4996f2e7de27a96504b5967fb53dc218b1c701c7c7b34d87f50f295"),
            listOf("mn")
        ),
        Model(
            TinyAsrFile("ku.tzf", 36787172, "9036cad19914bbdef6e57e75632c397bfea8a38fa2c247ac07098deb73e4b04a"),
            listOf("ku-Kurmanji", "ku-Sorani")
        ),
        Model(
            TinyAsrFile("bn.tzf", 35834382, "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791"),
            listOf("bn")
        ),
        Model(
            TinyAsrFile("gu-bn-pa-si-or-as.tzf", 38290793, "5199fb8981ed019731d7baa1b078043607814b9c10ee76f0ef741a4583d9c83d"),
            listOf("gu", "bn", "pa", "si", "or", "as")
        ),
        Model(
            TinyAsrFile("ta-te-kn-ml.tzf", 38749394, "650a602c38c3472f0edc7aed79419fa059dc1b8887dc2e49e2333503add04853"),
            listOf("ta", "te", "kn", "ml")
        ),
        Model(
            TinyAsrFile("am.tzf", 36730123, "51a75b6df8bdc1b1d220015c5a9849499dfe63b8e1c59b7e9d4fa5777f6bb827"),
            listOf("am")
        ),
    )

    val languages: List<String> = models.flatMap { it.languages }.distinct()

    /** The model for [language] that also covers most of [selected], so that fewer files are downloaded. */
    fun modelFor(language: String, selected: Collection<String>): Model? =
        models.filter { language in it.languages }
            .maxByOrNull { model -> model.languages.count { it in selected } }

    /** The known languages of a saved selection, or the language of the device and English. */
    fun resolveSelection(selected: Collection<String>?, deviceLocale: Locale): List<String> =
        languages.filter { it in selected.orEmpty() }
            .ifEmpty { listOfNotNull(fromLocale(deviceLocale), "en").distinct() }

    fun displayName(code: String, inLocale: Locale): String {
        val locale = Locale.forLanguageTag(
            when (code) {
                "no-Bokmål" -> "nb"
                "no-Nynorsk" -> "nn"
                "sr_latn" -> "sr-Latn"
                "ku-Kurmanji" -> "ku"
                "ku-Sorani" -> "ckb"
                else -> code
            }
        )
        return locale.getDisplayName(inLocale).replaceFirstChar { it.titlecase(inLocale) }
    }

    private fun fromLocale(locale: Locale): String? {
        val code = when (val language = Locale.forLanguageTag(locale.toLanguageTag()).language) {
            "nb", "no" -> "no-Bokmål"
            "nn" -> "no-Nynorsk"
            "ku" -> "ku-Kurmanji"
            "ckb" -> "ku-Sorani"
            // Codes that Java used before their ISO 639 revision
            "iw" -> "he"
            "in" -> "id"
            "uz" -> if (locale.script == "Cyrl") "uz-Cyrl" else "uz-Latn"
            "sr" -> if (locale.script == "Latn") "sr_latn" else "sr"
            "zh" -> {
                val traditional = locale.script == "Hant" ||
                    (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))
                if (traditional) "zh-Hant" else "zh-Hans"
            }

            else -> language
        }
        return code.takeIf { it in languages }
    }

    /** Downloads [file] into [directory] unless it is already there. */
    @Throws(IOException::class)
    fun ensure(directory: File, file: TinyAsrFile): File {
        val target = File(directory, file.name)
        if (target.exists()) return target
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Cannot create $directory")
        }
        val partial = File(directory, "${file.name}.part")
        try {
            download(file, partial)
            if (!partial.renameTo(target)) throw IOException("Cannot save ${file.name}")
        } finally {
            partial.delete()
        }
        return target
    }

    private fun download(file: TinyAsrFile, output: File) {
        val connection = URL("$BASE_URL${file.name}.gz").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            // The file is hashed as published
            connection.setRequestProperty("Accept-Encoding", "identity")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")

            val hashed = DigestInputStream(
                connection.inputStream,
                MessageDigest.getInstance("SHA-256")
            )
            GZIPInputStream(hashed).use { input ->
                output.outputStream().use { input.copyTo(it) }
                // What gzip did not need to read still belongs to the hash
                val rest = ByteArray(DEFAULT_BUFFER_SIZE)
                while (hashed.read(rest) >= 0) Unit
            }
            val sha256 = hashed.messageDigest.digest().joinToString("") { "%02x".format(it) }
            if (sha256 != file.sha256) throw IOException("${file.name} is corrupted")
        } finally {
            connection.disconnect()
        }
    }
}
