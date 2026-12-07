package com.echos.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.util.Log
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.pow
import kotlin.random.Random

private data class WordEntry(val category: String, val text: String, val weight: Int = 1, val custom: Boolean = false)

class MainActivity : Activity(), SensorEventListener {
    companion object {
        private const val GOOGLE_SIGN_IN_REQUEST = 7104
        // GhostTube 6.2.5 initializes gv0.B to 0.5 and the decompiled
        // app code contains no runtime assignment that changes this value.
        private const val GHOSTTUBE_FIXED_COEFFICIENT = 0.5f
    }
    private val bg = Color.rgb(5, 10, 22)
    private val panel = Color.rgb(13, 24, 43)
    private val panel2 = Color.rgb(20, 39, 67)
    private val accent = Color.rgb(53, 160, 255)
    private val white = Color.rgb(239, 246, 255)
    private val muted = Color.rgb(139, 162, 190)
    private val orange = Color.rgb(255, 190, 90)
    private val red = Color.rgb(255, 105, 125)

    private lateinit var sensors: SensorManager
    private var magnetic: Sensor? = null
    private var magneticUncalibrated: Sensor? = null
    private var accelerometer: Sensor? = null
    private var accelerometerUncalibrated: Sensor? = null
    private var gyroscope: Sensor? = null
    private var gyroscopeUncalibrated: Sensor? = null
    private var linearAccelerometer: Sensor? = null
    private var proximity: Sensor? = null
    private var lightSensor: Sensor? = null
    private var pressureSensor: Sensor? = null
    private var humiditySensor: Sensor? = null
    private var ambientTemperatureSensor: Sensor? = null
    private val fallbackLastValues = mutableMapOf<Int, Double>()
    private var fallbackLastProximityNear: Boolean? = null
    private val lastMotionMagnitudes = mutableMapOf<Int, Double>()
    private var motionThread: HandlerThread? = null
    private var lastMotionSignatureAt = 0L
    private var accelerometerThread: HandlerThread? = null
    private var gyroscopeThread: HandlerThread? = null
    private var magneticThread: HandlerThread? = null
    private var proximityThread: HandlerThread? = null
    private val gravityVector = FloatArray(3)
    private var gravityInitialized = false
    private var magneticReference = Double.NaN
    private var magneticReferenceVector: DoubleArray? = null
    private var magneticCandidateSamples = 0
    private var magneticCandidateSince = 0L
    private var lastMagneticEventAt = 0L
    private val motionTriggerActive = mutableMapOf<String, Boolean>()
    private val motionReferenceMagnitude = mutableMapOf<String, Double>()
    private var lastProximityNear: Boolean? = null
    private val registeredSensorTypes = mutableSetOf<Int>()
    private var speechEngine: TextToSpeech? = null
    private var speechReady = false
    private var neuralVoiceEngine: NeuralVoiceEngine? = null
    private var piperVoiceEngine: PiperFrenchVoiceEngine? = null
    private var neuralSpeechThread: Thread? = null
    private var downloadThread: Thread? = null
    private val dynamicVoicesEnabled = true
    private var dynamicVoices: List<Voice> = emptyList()
    private var defaultFrenchVoice: Voice? = null
    private lateinit var voiceInfoView: TextView
    private val motionSamples = mutableMapOf<String, MutableList<Double>>()
    private val motionStableSince = mutableMapOf<String, Long>()

    private val baseEntries = mutableListOf<WordEntry>()
    private val ghostTubeEntries = mutableListOf<WordEntry>()
    private val customEntries = mutableListOf<WordEntry>()
    private val customCategories = mutableSetOf<String>()
    private val activeCategories = mutableSetOf<String>()
    private val history = mutableListOf<String>()
    // Avoid re-uploading every historical document after each new word/snapshot.
    private val historyCloudSyncedIds = mutableSetOf<String>()
    private val historyCloudPendingIds = mutableSetOf<String>()
    private var lastSensorUiUpdateAt = 0L
    private val calibrationValues = mutableListOf<Float>()
    private val magneticCalibrationSamples = mutableListOf<DoubleArray>()
    private var calibratedMagneticNorth: DoubleArray? = null

    private var sensitivity = 0.5f
    private var sessionActive = false
    private var calibrating = false
    private var calibrated = false
    private var baseline = 0f
    private var noiseFloor = 0.08f
    private var magneticMagnitude = 0f
    private var magneticDelta = 0f
    private var lastMagneticSignature = ""
    private var accelerationMagnitude = 0f
    private var rotationMagnitude = 0f
    private var nextWordAt = 0L
    private var shuffledWordIndexes = mutableListOf<Int>()
    private var currentMode = "MAGNÉTIQUE"
    // Profils de capteurs inspirés des applications publiques ; leurs algorithmes internes ne sont pas publiés.
    private var engineMode = "GHOSTTUBE"
    // Le pool GhostTube reste isolé pour conserver sa taille et son ordre d'index.
    private var dictionaryMode = "GHOSTTUBE"

    private lateinit var statusView: TextView
    private lateinit var fieldView: TextView
    private lateinit var deltaView: TextView
    private lateinit var wordView: TextView
    private lateinit var sessionButton: Button
    private lateinit var sensitivityLabel: TextView
    private lateinit var sensorLabel: TextView
    private lateinit var historyContainer: LinearLayout
    private lateinit var categoriesButton: Button
    private lateinit var recentWordsView: TextView
    private lateinit var customWordsContainer: LinearLayout
    private lateinit var accountStatusView: TextView
    private lateinit var googleSignInButton: Button
    private lateinit var signOutButton: Button

    private var firebaseAuth: FirebaseAuth? = null
    private var firestore: FirebaseFirestore? = null
    private var customSyncListener: ListenerRegistration? = null
    private var historySyncListener: ListenerRegistration? = null
    private var settingsSyncListener: ListenerRegistration? = null
    private var settingsInitialSyncDone = false
    private var syncStatusMessage = "En attente de synchronisation"
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var applyingRemoteSync = false
    private var customInitialSyncDone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        magnetic = sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        magneticUncalibrated = sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED)
        accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        accelerometerUncalibrated = if (accelerometer == null) sensors.getDefaultSensor(35) else null
        gyroscope = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        gyroscopeUncalibrated = if (gyroscope == null) sensors.getDefaultSensor(16) else null
        linearAccelerometer = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        proximity = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        lightSensor = sensors.getDefaultSensor(Sensor.TYPE_LIGHT)
        pressureSensor = sensors.getDefaultSensor(Sensor.TYPE_PRESSURE)
        humiditySensor = sensors.getDefaultSensor(Sensor.TYPE_RELATIVE_HUMIDITY)
        ambientTemperatureSensor = sensors.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE)
        loadDictionary()
        loadPreferences()
        initializeFirebaseSync()
        initializeSpeech()
        buildInterface()
        refreshSensorStatus()
        refreshAccountUi()
    }

    private fun loadDictionary() {
        try {
            val json = assets.open("dictionary_fr.json").bufferedReader().use { it.readText() }
            val root = JSONObject(json)
            val array = root.getJSONArray("entries")
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                baseEntries.add(WordEntry(item.getString("category"), item.getString("text").lowercase(Locale.ROOT), item.optInt("weight", 1)))
            }
        } catch (e: Exception) {
            baseEntries.clear()
            baseEntries.addAll(listOf(
                WordEntry("Réponses", "OUI"), WordEntry("Réponses", "NON"),
                WordEntry("Émotions", "PEUR"), WordEntry("Lieux", "MAISON")
            ))
        }
        // Normalisation globale : même les entrées de secours et les anciens
        // dictionnaires sont affichés, prononcés et utilisés en minuscules.
        baseEntries.replaceAll { it.copy(text = it.text.lowercase(Locale.ROOT)) }
        // Ajout non destructif : le thème grec est disponible dans toutes les installations.
        baseEntries.addAll(greekMythologyEntries().map { it.copy(text = it.text.lowercase(Locale.ROOT)) })
        loadGhostTubeDictionary()
    }

    private fun loadGhostTubeDictionary() {
        try {
            val encoded = assets.open("ghosttube_free_fr.json.gz.b64").bufferedReader().use { it.readText().trim() }
            val compressed = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
            val decoded = GZIPInputStream(ByteArrayInputStream(compressed)).bufferedReader().use { it.readText() }
            val entries = JSONObject(decoded).getJSONArray("entries")
            for (i in 0 until entries.length()) {
                val item = entries.getJSONObject(i)
                val entry = WordEntry(
                    item.getString("category"),
                    item.getString("text").lowercase(Locale.ROOT),
                    item.optInt("weight", 1)
                )
                ghostTubeEntries.add(entry)
            }
            // Les mots GhostTube sont ajoutés au dictionnaire visible, sans effacer
            // les mots ECHOS existants. Leur pool de signatures reste séparé.
            baseEntries.addAll(0, ghostTubeEntries)
            Log.i("ECHOS_DICTIONARY", "Dictionnaire français GhostTube chargé : ${ghostTubeEntries.size} entrées")
        } catch (e: Exception) {
            Log.e("ECHOS_DICTIONARY", "Impossible de charger le dictionnaire GhostTube", e)
        }
    }

    private fun greekMythologyEntries(): List<WordEntry> {
        val category = "Mythologie grecque"
        val names = listOf(
            "ZEUS", "HÉRA", "POSÉIDON", "HADÈS", "DÉMÉTER", "HESTIA", "ATHÉNA",
            "APOLLON", "ARTÉMIS", "ARÈS", "APHRODITE", "HÉPHAÏSTOS", "HERMÈS",
            "DIONYSOS", "PERSÉPHONE", "ÉROS", "HÉCATE", "HÉLIOS", "SÉLÉNÉ",
            "ÉOS", "NIKÉ", "IRIS", "THANATOS", "HYPNOS", "MORPHÉE", "NÉMÉSIS",
            "GAÏA", "OURANOS", "CRONOS", "RHÉA", "PROMÉTHÉE", "ATLAS",
            "ACHILLE", "ULYSSE", "PERSÉE", "HÉRACLÈS", "THÉSÉE", "ORPHÉE",
            "MÉDUSE", "MINOTAURE", "PÉGASE", "CERBÈRE", "CHIRON", "CASSANDRE"
        )
        val places = listOf(
            "OLYMPE", "DELPHES", "ATHÈNES", "SPARTE", "CORINTHE", "THÈBES",
            "TROIE", "MYCÈNES", "ARGOS", "ÉLEUSIS", "DODONE", "DÉLOS",
            "CRÈTE", "KNOSSOS", "ITHAQUE", "LACÉDÉMONE", "MONT PARNASSE",
            "MONT OLYMPE", "STYX", "ACHÉRON", "CHAMPS ÉLYSÉES", "TARTARE",
            "LABYRINTHE DE CRÈTE", "TEMPLE D'APOLLON", "PARTHÉNON",
            "SANCTUAIRE DE DELPHES", "TEMPLE D'ATHÉNA", "TEMPLE DE ZEUS"
        )
        val concepts = listOf(
            "ORACLE", "PROPHÉTIE", "DESTIN", "FATALITÉ", "PANthÉON".uppercase(),
            "MYTHOLOGIE", "DIVINITÉ", "IMMORTEL", "HÉROS", "HÉROÏNE",
            "TITAN", "TITANIDE", "MUSE", "NYMPHE", "SATYRE", "CENTAURE",
            "SIRÈNE", "CYCLOPE", "GORGONE", "HYDRE", "HARPIE", "FURIE",
            "ÉNIGME DU SPHINX", "FIL D'ARIANE", "POMME DE DISCORDE",
            "BOÎTE DE PANDORE", "TALON D'ACHILLE", "CHEVAL DE TROIE",
            "TOISON D'OR", "CADUCÉE", "TRIDENT", "ÉGIDE", "FOUDRE DE ZEUS",
            "ARC D'ARTÉMIS", "LYRE D'APOLLON", "CASQUE D'HADÈS",
            "LAURIER", "OLIVIER SACRÉ", "FEU SACRÉ", "AMBROISIE", "NECTAR"
        )
        val phrases = listOf(
            "QUI ES-TU, ZEUS ?", "ZEUS T'ENTEND", "PARLE, ORACLE",
            "LE DESTIN EST ÉCRIT", "RIEN N'EST ÉCRIT", "JE CONNAIS TON DESTIN",
            "UNE PROPHÉTIE", "L'ORACLE A PARLÉ", "VA À DELPHES",
            "REGARDE VERS L'OLYMPE", "SOUS LA PROTECTION D'ATHÉNA",
            "POSÉIDON EST EN COLÈRE", "HADÈS T'ATTEND", "LE STYX",
            "TRAVERSE LE STYX", "SOUVIENS-TOI DE TROIE", "JE VIENS DE L'OLYMPE",
            "UN DIEU EST PARMI NOUS", "LES DIEUX OBSERVENT",
            "LES MUSES M'INSPIRENT", "LE TEMPS DES HÉROS",
            "LE MONDE DES MORTS", "LE ROYAUME D'HADÈS",
            "LA COLÈRE DES DIEUX", "LE SILENCE DE L'ORACLE",
            "UNE OFFRANDE", "UN SACRIFICE", "UN SERMENT", "UNE MALÉDICTION",
            "UNE BÉNÉDICTION", "L'ÂGE DES TITANS", "LE RETOUR D'ULYSSE"
        )
        return (names + places + concepts + phrases).distinct().map { WordEntry(category, it, 1) }
    }

    private fun loadPreferences() {
        val p = getSharedPreferences("echos_preferences", MODE_PRIVATE)
        // GhostTube 6.2.5 initialise son coefficient interne B à 0,5.
        // Migration unique : corrige l'ancien défaut ECHOS trop élevé.
        if (!p.getBoolean("ghosttube_sensor_v1", false)) {
            sensitivity = 0.5f
            p.edit().putFloat("sensitivity", 0.5f).putBoolean("ghosttube_sensor_v1", true).apply()
        } else {
            sensitivity = p.getFloat("sensitivity", 0.5f).coerceIn(0f, 1f)
        }
        engineMode = p.getString("engine_mode", "GHOSTTUBE") ?: "GHOSTTUBE"
        dictionaryMode = p.getString("dictionary_mode", "GHOSTTUBE") ?: "GHOSTTUBE"
        // In GhostTube mode the coefficient is fixed at 0.5 in version 6.2.5.
        if (engineMode == "GHOSTTUBE") {
            sensitivity = GHOSTTUBE_FIXED_COEFFICIENT
            p.edit().putFloat("sensitivity", GHOSTTUBE_FIXED_COEFFICIENT).apply()
        }
        baseline = p.getFloat("baseline", 0f)
        noiseFloor = p.getFloat("noise_floor", 0.08f)
        calibrated = p.getBoolean("calibrated", false)
        val northX = p.getFloat("magnetic_north_x", Float.NaN).toDouble()
        val northY = p.getFloat("magnetic_north_y", Float.NaN).toDouble()
        val northZ = p.getFloat("magnetic_north_z", Float.NaN).toDouble()
        calibratedMagneticNorth = if (calibrated && northX.isFinite() && northY.isFinite() && northZ.isFinite()) {
            doubleArrayOf(northX, northY, northZ)
        } else null
        val cats = p.getString("active_categories", "")!!.split("\n").filter { it.isNotBlank() }
        val categoryAliases = mapOf("Personnes" to "Personnes et identité", "Sensations" to "Sensations et corps")
        if (cats.isEmpty()) activeCategories.addAll(baseEntries.map { it.category }.distinct())
        else activeCategories.addAll(cats.map { categoryAliases[it] ?: it })
        // Active une seule fois la catégorie de mythologie grecque sur les installations existantes.
        if (!p.getBoolean("greek_mythology_v1_initialized", false)) {
            activeCategories.add("Mythologie grecque")
            p.edit().putBoolean("greek_mythology_v1_initialized", true).apply()
        }
        val savedCats = p.getString("custom_categories", "")!!.split("\n").filter { it.isNotBlank() }
        customCategories.addAll(savedCats)
        try {
            val arr = JSONArray(p.getString("custom_entries", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                customEntries.add(WordEntry(o.getString("category"), o.getString("text").lowercase(Locale.ROOT), 1, true))
            }
        } catch (_: Exception) {}
        // One-time migration from ECHOS 1.0.x custom-word storage.
        val legacyWords = p.getString("custom_words", "")!!.split("\n").filter { it.isNotBlank() }
        if (legacyWords.isNotEmpty() && customEntries.isEmpty()) {
            customCategories.add("Personnalisés")
            activeCategories.add("Personnalisés")
            legacyWords.forEach { customEntries.add(WordEntry("Personnalisés", it.lowercase(Locale.ROOT), 1, true)) }
            saveCustomDictionary()
        }
        // The expanded library introduces new categories; activate them on the first v2 dictionary launch.
        if (!p.getBoolean("dictionary_v2_initialized", false)) {
            activeCategories.addAll(baseEntries.map { it.category }.distinct())
            p.edit().putBoolean("dictionary_v2_initialized", true).apply()
        }
        // Active une seule fois la nouvelle catégorie de prénoms pour les installations existantes.
        if (!p.getBoolean("first_names_v1_initialized", false)) {
            if (baseEntries.any { it.category == "Prénoms" }) activeCategories.add("Prénoms")
            p.edit().putBoolean("first_names_v1_initialized", true).apply()
        }
        // Migration : rend la nouvelle catégorie Âges disponible immédiatement
        // sans modifier les catégories que l'utilisateur a déjà désactivées.
        if (!p.getBoolean("ages_category_v1_initialized", false)) {
            if (baseEntries.any { it.category == "Âges" }) activeCategories.add("Âges")
            p.edit().putBoolean("ages_category_v1_initialized", true).apply()
        }
        // Active une seule fois les nouvelles catégories du dictionnaire 1.2.0
        // sur les installations existantes, sans réactiver les catégories
        // que l'utilisateur avait volontairement désactivées par la suite.
        if (!p.getBoolean("dictionary_v4_categories_initialized", false)) {
            val newCategories = setOf("Questions et identité", "Couleurs", "Moyens de transport", "Pays", "Objets du quotidien")
            activeCategories.addAll(baseEntries.map { it.category }.filter { it in newCategories })
            p.edit().putBoolean("dictionary_v4_categories_initialized", true).apply()
        }
        history.addAll(p.getString("history", "")!!.split("\n").filter { it.isNotBlank() })
    }

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            fitsSystemWindows = true
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setBackgroundColor(Color.rgb(3, 7, 17))
        }
        val brandRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val brand = text("ECHOS", 25, white, true).apply { letterSpacing = 0.16f }
        brandRow.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        brandRow.addView(text("● CAPTEURS ACTIFS", 10, accent, true))
        header.addView(brandRow)
        header.addView(text("DÉTECTION ENVIRONNEMENTALE", 10, muted, true))
        root.addView(header)

        val content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        fun makePage(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(22))
            setBackgroundColor(bg)
        }
        fun heading(title: String, subtitle: String): View {
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(16)) }
            box.addView(text(title, 21, white, true))
            box.addView(text(subtitle, 11, muted))
            return box
        }
        fun scrollPage(page: LinearLayout): ScrollView = ScrollView(this).apply {
            isFillViewport = true
            addView(page)
        }
        val pages = mutableListOf<View>()

        val home = makePage()
        home.addView(heading("Accueil", "Ta session ECHOS en un coup d'œil"))
        val startCard = card().apply {
            background = rounded(Color.rgb(10, 31, 58), 20)
            setPadding(dp(16), dp(18), dp(16), dp(18))
        }
        startCard.addView(text("SESSION EN COURS", 10, accent, true))
        sessionButton = button("▶   DÉMARRER LA SESSION") { toggleSession() }.apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(accent, 14)
            setTextColor(Color.rgb(3, 12, 27))
            layoutParams = LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(14) }
        }
        startCard.addView(sessionButton)
        home.addView(startCard)
        home.addView(space(14))

        val sensCard = card()
        val sensRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sensRow.addView(text("SENSIBILITÉ", 11, accent, true), LinearLayout.LayoutParams(0, -2, 1f))
        sensitivityLabel = text("", 13, white, true)
        sensRow.addView(sensitivityLabel)
        sensCard.addView(sensRow)
        sensCard.addView(SeekBar(this).apply {
            max = 100
            progress = ((if (engineMode == "GHOSTTUBE") GHOSTTUBE_FIXED_COEFFICIENT else sensitivity) * 100).toInt()
            isEnabled = engineMode != "GHOSTTUBE"
            alpha = if (engineMode == "GHOSTTUBE") 0.55f else 1f
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    sensitivity = progress / 100f
                    updateSensitivityLabel()
                    savePreferences()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        })
        home.addView(sensCard)
        home.addView(space(14))
        // Zone de résultat principale : le mot déclenché reste visible en très grand.
        val detectedCard = card().apply {
            background = rounded(Color.rgb(8, 22, 43), 20)
            setPadding(dp(18), dp(22), dp(18), dp(22))
            gravity = Gravity.CENTER
        }
        detectedCard.addView(text("DERNIER MOT DÉTECTÉ", 10, accent, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.10f
        })
        wordView = text("EN ATTENTE", 38, white, true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(0, dp(16), 0, dp(12))
            maxLines = 2
            includeFontPadding = true
        }
        detectedCard.addView(wordView, LinearLayout.LayoutParams(-1, -2))
        home.addView(detectedCard)
        home.addView(space(14))
        home.addView(text("MOTS RÉCENTS", 11, accent, true))
        recentWordsView = text("Aucun mot détecté pour le moment.", 13, muted)
        recentWordsView.setLineSpacing(dp(5).toFloat(), 1f)
        val recentCard = card()
        recentCard.addView(recentWordsView)
        home.addView(recentCard)
        home.addView(space(12))
        val sensorCard = card()
        sensorCard.addView(text("CAPTEURS", 10, accent, true))
        statusView = text("En attente", 12, white, true)
        sensorCard.addView(statusView)
        fieldView = text("Champ magnétique : —", 11, muted)
        sensorCard.addView(fieldView)
        deltaView = text("Variation : —", 11, muted)
        sensorCard.addView(deltaView)
        sensorLabel = text("", 10, muted)
        sensorCard.addView(sensorLabel)
        home.addView(sensorCard)
        pages.add(scrollPage(home))

        val historyPage = makePage()
        historyPage.addView(heading("Historique", "Tous les mots prononcés, du plus récent au plus ancien"))
        historyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        historyPage.addView(historyContainer)
        historyPage.addView(button("EFFACER L'HISTORIQUE") {
            AlertDialog.Builder(this).setTitle("Effacer l'historique ?")
                .setMessage("Tous les mots enregistrés seront supprimés.")
                .setNegativeButton("Annuler", null)
                .setPositiveButton("Effacer") { _, _ -> clearHistoryEverywhere() }
                .show()
        }, match())
        pages.add(scrollPage(historyPage))

        val customPage = makePage()
        val customHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val customTitles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        customTitles.addView(text("Personnalisé", 21, white, true))
        customTitles.addView(text("Tes mots et phrases personnelles", 11, muted))
        customHeader.addView(customTitles, LinearLayout.LayoutParams(0, -2, 1f))
        val addButton = TextView(this).apply {
            text = "+"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(3, 12, 27))
            background = rounded(accent, 14)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { addCustomWord() }
        }
        customHeader.addView(addButton)
        customPage.addView(customHeader)
        customPage.addView(space(14))
        val customIntro = card()
        customIntro.addView(text("MON DICTIONNAIRE PERSONNEL", 10, accent, true))
        customIntro.addView(text("Ajoute tes propres mots et phrases. Ils sont sauvegardés localement sur cet appareil.", 11, muted))
        customPage.addView(customIntro)
        customPage.addView(space(10))
        customWordsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        customPage.addView(customWordsContainer)
        pages.add(scrollPage(customPage))

        val settingsPage = makePage()
        settingsPage.addView(heading("Paramètres", "Contrôle complet du dictionnaire et de l'application"))
        val dictionaryCard = card()
        dictionaryCard.addView(text("DICTIONNAIRE COMPLET", 10, accent, true))
        dictionaryCard.addView(text("${baseEntries.size + customEntries.size} mots et expressions · dont ${ghostTubeEntries.size} entrées GhostTube FR", 15, white, true))
        dictionaryCard.addView(text(if (dictionaryMode == "GHOSTTUBE") "Pool GhostTube FR gratuit · 750 entrées pondérées. Le mélange aléatoire est indépendant de l'autre application, donc le même mot simultané n'est pas garanti." else "Sélection actuelle : pool complet GhostTube + ECHOS. Les index ne correspondent plus à GhostTube.", 11, muted))
        dictionaryCard.addView(button(if (dictionaryMode == "GHOSTTUBE") "MODE ACTUEL : GHOSTTUBE · CHANGER" else "MODE ACTUEL : COMPLET ECHOS + GHOSTTUBE · CHANGER") { chooseDictionaryMode() }, match())
        dictionaryCard.addView(button("OUVRIR TOUT LE DICTIONNAIRE") { showDictionary() }, match())
        dictionaryCard.addView(button("GÉRER LES CATÉGORIES ACTIVES") { chooseCategories() }, match())
        categoriesButton = button("${activeCategories.size} catégories actives") { chooseCategories() }
        dictionaryCard.addView(categoriesButton, match())
        settingsPage.addView(dictionaryCard)
        settingsPage.addView(space(12))
        val engineCard = card()
        engineCard.addView(text("PROFIL DE CAPTEURS", 10, accent, true))
        engineCard.addView(text("Choisis les familles de capteurs utilisées. Les profils Necrometer et Spirit Talker sont des adaptations inspirées de leur fonctionnement décrit publiquement, pas des copies de leurs algorithmes propriétaires.", 11, muted))
        engineCard.addView(button("MOTEUR : " + engineMode.replace("_", " ")) { chooseEngine() }, match())
        settingsPage.addView(engineCard)
        settingsPage.addView(space(12))
        val sensorsCard = card()
        sensorsCard.addView(text("CAPTEURS ET CALIBRATION", 10, accent, true))
        sensorsCard.addView(button("CALIBRER LE CAPTEUR MAGNÉTIQUE") { startCalibration() }, match())
        sensorsCard.addView(text("La sensibilité se règle directement depuis l'accueil.", 11, muted))
        settingsPage.addView(sensorsCard)
        settingsPage.addView(space(12))
        val voiceCard = card()
        voiceCard.addView(text("VOIX FRANÇAISES", 10, accent, true))
        voiceInfoView = text("Recherche des voix françaises installées…", 11, muted)
        voiceCard.addView(voiceInfoView)
        voiceCard.addView(button("VOIX FRANÇAISE PHONÉTIQUE · INSTALLER / GÉRER") { managePiperVoicePack() }, match())
        voiceCard.addView(text("Piper phonémise le français avant la synthèse pour mieux traiter accents, syllabes et mots isolés. Une voix de base, avec variations Dynamic Voice (hauteur, rythme et chuchotement). Téléchargement unique, puis fonctionnement hors ligne.", 10, muted))
        voiceCard.addView(button("AUTRES VOIX IA · SUPERTONIC 3") { manageNeuralVoicePacks() }, match())
        voiceCard.addView(button("VOIX ANDROID (SECOURS)") { showFrenchVoicePicker() }, match())
        voiceCard.addView(text("DYNAMIC VOICE · TOUJOURS ACTIVE", 12, white, true))
        voiceCard.addView(text("Toutes les voix installées participent au même moteur dynamique : timbres graves, aigus, aériens, ralentis et chuchotés. ECHOS choisit une variation à partir de la signature numérique de chaque mot. Il n’existe plus de mode vocal séparé à activer.", 10, muted))
        settingsPage.addView(voiceCard)
        settingsPage.addView(space(12))
        val accountCard = card()
        accountCard.addView(text("COMPTE ET SYNCHRONISATION", 10, accent, true))
        accountStatusView = text("Non connecté · données enregistrées sur cet appareil", 12, muted)
        accountCard.addView(accountStatusView)
        googleSignInButton = button("SE CONNECTER AVEC GOOGLE") { startGoogleSignIn() }
        accountCard.addView(googleSignInButton, match())
        signOutButton = button("SE DÉCONNECTER") { signOutGoogle() }
        accountCard.addView(signOutButton, match())
        settingsPage.addView(accountCard)
        settingsPage.addView(space(12))
        val aboutCard = card()
        aboutCard.addView(text("À PROPOS", 10, accent, true))
        aboutCard.addView(text("ECHOS associe les lectures des capteurs de ton téléphone à des signatures du dictionnaire. Les variations peuvent avoir des causes environnementales ordinaires et ne constituent pas une preuve de phénomène paranormal.", 11, muted))
        settingsPage.addView(aboutCard)
        pages.add(scrollPage(settingsPage))

        pages.forEachIndexed { index, page ->
            content.addView(page, FrameLayout.LayoutParams(-1, -1))
            page.visibility = if (index == 0) View.VISIBLE else View.GONE
        }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(5), dp(6), dp(5), dp(8))
            setBackgroundColor(Color.rgb(3, 7, 17))
        }
        val labels = listOf("⌂\nACCUEIL", "◷\nHISTORIQUE", "+\nPERSONNALISÉ", "⚙\nPARAMÈTRES")
        labels.forEachIndexed { index, label ->
            val item = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 9f
                setLineSpacing(dp(2).toFloat(), 1f)
                setTextColor(if (index == 0) accent else muted)
                setPadding(0, dp(8), 0, dp(8))
                setOnClickListener {
                    pages.forEachIndexed { i, page -> page.visibility = if (i == index) View.VISIBLE else View.GONE }
                    for (child in 0 until nav.childCount) (nav.getChildAt(child) as? TextView)?.setTextColor(if (child == index) accent else muted)
                    if (index == 1) refreshHistory()
                    if (index == 2) refreshCustomWords()
                }
            }
            nav.addView(item, LinearLayout.LayoutParams(0, dp(58), 1f))
        }
        root.addView(nav)
        setContentView(root)
        updateSensitivityLabel()
        refreshHistory()
        refreshCustomWords()
        refreshSensorStatus()
    }

    private fun chooseDictionaryMode() {
        val labels = arrayOf(
            "GhostTube 6.2.5 · pool français gratuit (tirage aléatoire indépendant)",
            "Complet · GhostTube + tous les mots ECHOS (index différents)"
        )
        val values = arrayOf("GHOSTTUBE", "ECHOS_PLUS")
        val selected = values.indexOf(dictionaryMode).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Dictionnaire utilisé par les signatures")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                dictionaryMode = values[which]
                savePreferences()
                if (sessionActive) {
                    sessionActive = false
                    stopGhostTubeSensorListeners()
                    if (::sessionButton.isInitialized) sessionButton.text = "DÉMARRER LA SESSION"
                    addHistory("Dictionnaire changé · $dictionaryMode")
                }
                dialog.dismiss()
                toast(if (dictionaryMode == "GHOSTTUBE") "Pool GhostTube FR sélectionné · tirage indépendant" else "Dictionnaire complet sélectionné · index différents")
                recreate()
            }.setNegativeButton("Annuler", null).show()
    }

    private fun chooseEngine() {
        val labels = arrayOf(
            "GhostTube · magnétomètre + accéléromètre + gyroscope",
            "Necrometer · magnétomètre uniquement",
            "Spirit Talker · capteurs multiples"
        )
        val values = arrayOf("GHOSTTUBE", "NECROMETER", "SPIRIT_TALKER")
        val selected = values.indexOf(engineMode).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Profil de capteurs")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                engineMode = values[which]
                if (engineMode == "GHOSTTUBE") sensitivity = GHOSTTUBE_FIXED_COEFFICIENT
                getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
                    .putString("engine_mode", engineMode)
                    .putFloat("sensitivity", sensitivity)
                    .apply()
                if (::sessionButton.isInitialized && sessionActive) {
                    sessionActive = false
                    stopGhostTubeSensorListeners()
                    sessionButton.text = "DÉMARRER LA SESSION"
                    addHistory("Moteur changé · $engineMode")
                }
                refreshSensorStatus()
                dialog.dismiss()
                toast("Profil sélectionné : " + engineMode.replace("_", " "))
                // Met à jour le bouton du profil dans les paramètres au prochain affichage.
                recreate()
            }.setNegativeButton("Annuler", null).show()
    }

    private fun updateSensitivityLabel() {
        if (engineMode == "GHOSTTUBE") {
            sensitivityLabel.text = "50 % · fixe (GhostTube 6.2.5)"
            return
        }
        val percent = (sensitivity * 100).toInt()
        val level = when {
            percent < 25 -> "Faible"
            percent < 55 -> "Modérée"
            percent < 80 -> "Élevée"
            else -> "Très élevée"
        }
        sensitivityLabel.text = "$percent % · $level"
    }

    private fun initializeSpeech() {
        speechEngine = TextToSpeech(this) { status ->
            speechReady = status == TextToSpeech.SUCCESS
            if (!speechReady) {
                runOnUiThread {
                    if (::voiceInfoView.isInitialized) voiceInfoView.text = "Synthèse vocale indisponible. Vérifie le moteur de synthèse Android."
                }
                return@TextToSpeech
            }
            val engine = speechEngine ?: return@TextToSpeech
            try {
                val french = Locale.FRANCE
                if (engine.isLanguageAvailable(french) >= TextToSpeech.LANG_AVAILABLE) engine.language = french
                val voices = engine.voices ?: emptySet()
                // Garder toutes les voix françaises, y compris celles nécessitant le réseau.
                // Les voix locales sont privilégiées pour rester utilisables hors ligne.
                dynamicVoices = voices
                    .filter { it.locale.language.equals("fr", ignoreCase = true) }
                    .sortedWith(
                        compareBy<Voice> { it.isNetworkConnectionRequired }
                            .thenBy { !it.locale.country.equals("FR", ignoreCase = true) }
                            .thenBy { it.name.lowercase(Locale.ROOT) }
                    )
                defaultFrenchVoice = dynamicVoices.firstOrNull { !it.isNetworkConnectionRequired }
                    ?: dynamicVoices.firstOrNull()
                defaultFrenchVoice?.let { engine.voice = it }
                engine.setPitch(1.0f)
                engine.setSpeechRate(0.92f)
                runOnUiThread {
                    refreshNeuralVoiceStatus()
                }
            } catch (e: Exception) {
                Log.e("ECHOS_TTS", "Initialisation des voix françaises impossible", e)
            }
        }
    }

    private fun showFrenchVoicePicker() {
        if (!speechReady) {
            toast("La synthèse vocale n'est pas encore prête.")
            return
        }
        if (dynamicVoices.isEmpty()) {
            toast("Aucune voix française installée dans le moteur Android.")
            return
        }
        val labels = dynamicVoices.map { voice ->
            val connection = if (voice.isNetworkConnectionRequired) "En ligne" else "Hors ligne"
            "${voice.name} · ${voice.locale.displayName} · $connection"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Tester les voix françaises")
            .setItems(labels) { _, which ->
                val selected = dynamicVoices[which]
                try {
                    speechEngine?.voice = selected
                    speechEngine?.setPitch(1.0f)
                    speechEngine?.setSpeechRate(0.92f)
                    val sample = "Bonjour. Ceci est un test de la voix française d'ECHOS."
                    speechEngine?.speak(sample, TextToSpeech.QUEUE_FLUSH, Bundle(), "echos-voice-test-${System.nanoTime()}")
                    toast("Voix sélectionnée : ${selected.name}")
                } catch (e: Exception) {
                    Log.e("ECHOS_TTS", "Test de voix impossible", e)
                    toast("Cette voix n'a pas pu être lancée.")
                }
            }
            .setNegativeButton("Fermer", null)
            .show()
    }

    private fun prepareFrenchSpeech(rawText: String): String {
        // Keep the original French orthography. The phonemizer needs accents,
        // capitalization and apostrophes to infer pronunciation correctly.
        var text = rawText.trim()
            .replace("&", " et ")
            .replace("/", " ")
            .replace(Regex("[_•…]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // Do not guess pronunciations with a tiny list of hand-written aliases.
        // Piper's French eSpeak NG front-end performs grapheme-to-phoneme conversion.
        val questionCue = Regex("^(est ce|es tu|êtes vous|qui|quoi|que|où|quand|comment|pourquoi|combien|avez vous|as tu|peux tu|veux tu|sais tu|y a t il)\\b", RegexOption.IGNORE_CASE)
        if (questionCue.containsMatchIn(text) && !text.endsWith("?")) text = text.trimEnd('.', '!', '…') + " ?"
        text = text.replace(Regex("\\s+([?!.,])"), "$1")
            .replace(Regex("([?!.,])(?=\\S)"), "$1 ")
            .replace(Regex("\\s+"), " ")
        return text
    }

    private fun fingerprintHexValue(fingerprint: String, index: Int, fallback: Int): Int {
        if (fingerprint.isEmpty()) return fallback
        return Character.digit(fingerprint[Math.floorMod(index, fingerprint.length)], 16)
            .takeIf { it >= 0 } ?: fallback
    }

    private fun refreshNeuralVoiceStatus() {
        if (!::voiceInfoView.isInitialized) return
        val installed = installedNeuralVoices()
        val piperReady = PiperFrenchVoicePack.isInstalled(this)
        voiceInfoView.text = when {
            piperReady -> "Moteur français phonétique Piper installé · lecture hors ligne active lorsque cette voix est sélectionnée."
            installed.isNotEmpty() -> "Supertonic 3 disponible · ${installed.size} profils IA. Pour corriger la prononciation française, installe aussi le moteur Piper phonétique."
            else -> "Aucun pack IA installé. Installe le moteur Piper français phonétique ou une voix Supertonic. Les voix Android restent disponibles en secours."
        }
    }

    private fun installedNeuralVoices(): List<FrenchNeuralVoice> =
        FrenchNeuralVoices.catalog.filter { FrenchNeuralVoices.isInstalled(this, it) }

    private fun managePiperVoicePack() {
        val installed = PiperFrenchVoicePack.isInstalled(this)
        if (installed) {
            AlertDialog.Builder(this)
                .setTitle("Voix française phonétique · Piper")
                .setMessage("Le moteur Piper français est installé. eSpeak NG convertit le texte en phonèmes avant la synthèse. Il fonctionne hors ligne. Voix Siwis : SIWIS French Speech Synthesis Database, University of Edinburgh (2017), CC BY 4.0.")
                .setPositiveButton("Utiliser cette voix") { _, _ ->
                    getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
                        .putString("neural_voice_selected", PiperFrenchVoicePack.ID)
                        .putLong("preferences_updated_at", System.currentTimeMillis()).apply()
                    syncPreferencesToCloud()
                    toast("Moteur français phonétique activé.")
                    refreshNeuralVoiceStatus()
                }
                .setNeutralButton("Écouter un test") { _, _ ->
                    getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
                        .putString("neural_voice_selected", PiperFrenchVoicePack.ID)
                        .putLong("preferences_updated_at", System.currentTimeMillis()).apply()
                    syncPreferencesToCloud()
                    speakWithPiperVoice("Écureuil. Accueil. Oignon. Fille. Aujourd'hui. S'il vous plaît.", "0123456789abcdef")
                }
                .setNegativeButton("Fermer", null)
                .show()
            return
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        val status = text("Connexion au serveur du modèle français…", 13, white)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
            addView(status)
            addView(progress, LinearLayout.LayoutParams(-1, dp(12)))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Installer la voix phonétique Piper")
            .setMessage("Téléchargement unique d'environ 65 Mo. Le modèle sera ensuite utilisable hors ligne.")
            .setView(box)
            .setNegativeButton("Annuler") { _, _ -> downloadThread?.interrupt() }
            .create()
        dialog.setOnCancelListener { downloadThread?.interrupt() }
        dialog.show()
        downloadThread = Thread {
            try {
                PiperFrenchVoicePack.downloadAndInstall(this) { value ->
                    runOnUiThread {
                        if (dialog.isShowing) {
                            progress.progress = value
                            status.text = when {
                                value >= 90 -> "Vérification du modèle et du dictionnaire phonétique…"
                                value >= 50 -> "Installation des données de prononciation : $value %"
                                else -> "Téléchargement du moteur : $value %"
                            }
                        }
                    }
                }
                runOnUiThread {
                    if (dialog.isShowing) dialog.dismiss()
                    getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
                        .putString("neural_voice_selected", PiperFrenchVoicePack.ID)
                        .putLong("preferences_updated_at", System.currentTimeMillis()).apply()
                    syncPreferencesToCloud()
                    toast("Voix française phonétique installée et activée.")
                    refreshNeuralVoiceStatus()
                }
            } catch (e: Exception) {
                Log.e("ECHOS_PIPER", "Installation du moteur français échouée", e)
                runOnUiThread {
                    if (dialog.isShowing) dialog.dismiss()
                    toast("Installation Piper échouée : ${e.localizedMessage ?: e.javaClass.simpleName}")
                }
            }
        }.also { it.start() }
    }

    private fun manageNeuralVoicePacks() {
        val voices = FrenchNeuralVoices.catalog
        val prefs = getSharedPreferences("echos_preferences", MODE_PRIVATE)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(12))
        }
        val explanation = text(
            "Choisis parmi 10 personnalités vocales françaises. Le pack IA est téléchargé une seule fois, puis toutes les voix fonctionnent hors ligne.",
            13, white
        )
        explanation.setPadding(0, 0, 0, dp(12))
        content.addView(explanation)

        val scroll = ScrollView(this).apply {
            isFillViewport = false
            addView(content)
        }
        val managerDialog = AlertDialog.Builder(this)
            .setTitle("Voix IA françaises · Supertonic 3")
            .setView(scroll)
            .setNegativeButton("Fermer", null)
            .create()

        fun chooseAndPreview(voice: FrenchNeuralVoice) {
            prefs.edit().putString("neural_voice_selected", voice.id)
                .putLong("preferences_updated_at", System.currentTimeMillis()).apply()
            syncPreferencesToCloud()
            toast("Voix neuronale sélectionnée : ${voice.label}")
            Thread {
                try {
                    val engine = neuralVoiceEngine ?: NeuralVoiceEngine(this).also { neuralVoiceEngine = it }
                    engine.speak("Bonjour. Cette voix IA française fonctionne hors ligne dans ECHOS.", voice, voice.speakerId, 1.0f, 4)
                } catch (e: Exception) {
                    Log.e("ECHOS_NEURAL", "Test neural impossible", e)
                    runOnUiThread { toast("Erreur moteur neural : ${e.localizedMessage ?: "inconnue"}") }
                }
            }.start()
        }

        fun startVoiceDownload(voice: FrenchNeuralVoice) {
            managerDialog.dismiss()
            val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = 0
            }
            val status = text("Connexion au serveur vocal…", 13, white)
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(8))
                addView(status)
                addView(progress, LinearLayout.LayoutParams(-1, dp(12)))
            }
            val dialog = AlertDialog.Builder(this)
                .setTitle("Téléchargement : ${voice.label}")
                .setView(box)
                .setNegativeButton("Masquer", null)
                .create()
            dialog.show()
            Thread {
                try {
                    FrenchNeuralVoices.downloadAndInstall(this, voice) { value ->
                        runOnUiThread {
                            progress.progress = value
                            status.text = when {
                                value >= 90 -> "Finalisation et vérification du pack…"
                                value in 46..89 -> "Extraction du modèle vocal : ${((value - 46) * 100 / 42).coerceIn(0, 100)} %"
                                value == 0 -> "Connexion au serveur vocal…"
                                else -> "Téléchargement : ${value * 100 / 45} %"
                            }
                        }
                    }
                    runOnUiThread {
                        dialog.dismiss()
                        prefs.edit().putString("neural_voice_selected", voice.id)
                            .putLong("preferences_updated_at", System.currentTimeMillis()).apply()
                        syncPreferencesToCloud()
                        toast("Pack vocal installé et sélectionné.")
                        refreshNeuralVoiceStatus()
                        manageNeuralVoicePacks()
                    }
                } catch (e: Exception) {
                    Log.e("ECHOS_NEURAL", "Installation pack vocal échouée", e)
                    runOnUiThread {
                        dialog.dismiss()
                        toast("Téléchargement échoué : ${e.localizedMessage ?: e.javaClass.simpleName}")
                        manageNeuralVoicePacks()
                    }
                }
            }.start()
        }

        voices.forEach { voice ->
            val installed = FrenchNeuralVoices.isInstalled(this, voice)
            val selected = prefs.getString("neural_voice_selected", "") == voice.id
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(10))
            }
            val label = text(voice.label, 15, white)
            row.addView(label)
            val state = text(
                if (installed) (if (selected) "Installée · sélectionnée" else "Installée · prête hors ligne")
                else "Non installée · ${voice.approximateSize}",
                12, white
            )
            state.setPadding(0, dp(3), 0, dp(6))
            row.addView(state)
            val action = Button(this).apply {
                text = if (installed) (if (selected) "Tester cette voix" else "Sélectionner et tester")
                    else "Télécharger le pack (${voice.approximateSize})"
                isAllCaps = false
                setOnClickListener {
                    if (installed) {
                        managerDialog.dismiss()
                        chooseAndPreview(voice)
                    } else {
                        startVoiceDownload(voice)
                    }
                }
            }
            row.addView(action, LinearLayout.LayoutParams(-1, dp(48)))
            content.addView(row)
            if (voice != voices.last()) {
                val separator = View(this).apply {
                    setBackgroundColor(0x44FFFFFF)
                }
                content.addView(separator, LinearLayout.LayoutParams(-1, dp(1)))
            }
        }
        managerDialog.show()
    }

    private fun speakWithSensorVoice(rawText: String, fingerprint: String) {
        val prefs = getSharedPreferences("echos_preferences", MODE_PRIVATE)
        if (prefs.getString("neural_voice_selected", null) == PiperFrenchVoicePack.ID &&
            PiperFrenchVoicePack.isInstalled(this)
        ) {
            speakWithPiperVoice(rawText, fingerprint)
            return
        }
        val installedNeural = installedNeuralVoices()
        if (installedNeural.isNotEmpty()) {
            val prefs = getSharedPreferences("echos_preferences", MODE_PRIVATE)
            val selectedId = prefs.getString("neural_voice_selected", null)
            val voice = if (dynamicVoicesEnabled && installedNeural.size > 1) {
                installedNeural[fingerprintHexValue(fingerprint, 4, 0) % installedNeural.size]
            } else {
                installedNeural.firstOrNull { it.id == selectedId } ?: installedNeural.first()
            }
            val seed = fingerprintHexValue(fingerprint, 8, 8)
            val style = if (dynamicVoicesEnabled) seed % 5 else 4
            val rate = when (style) {
                0 -> 0.84f + (fingerprintHexValue(fingerprint, 7, 8) / 15f) * 0.12f
                3 -> 0.78f + (fingerprintHexValue(fingerprint, 7, 8) / 15f) * 0.10f
                else -> 0.88f + (fingerprintHexValue(fingerprint, 7, 8) / 15f) * 0.18f
            }
            val neural = neuralVoiceEngine ?: NeuralVoiceEngine(this).also { neuralVoiceEngine = it }
            val question = prepareFrenchSpeech(rawText).endsWith("?")
            neural.stop()
            speechEngine?.stop()
            neuralSpeechThread?.interrupt()
            neuralSpeechThread = Thread {
                try {
                    neural.speak(prepareFrenchSpeech(rawText), voice, voice.speakerId, rate, style, question, style == 0)
                } catch (e: Exception) {
                    Log.e("ECHOS_NEURAL", "Synthèse neuronale impossible", e)
                    // The previous Android TTS path remains a safe fallback if model/runtime fails.
                    val details = e.message?.take(140)?.let { " ($it)" } ?: ""
                    runOnUiThread { toast("Voix neuronale échouée$details · secours Android") }
                    runOnUiThread { speakWithSensorVoiceAndroid(rawText, fingerprint) }
                }
            }.also { it.start() }
            return
        }
        if (!speechReady) return
        val engine = speechEngine ?: return
        val spokenText = prepareFrenchSpeech(rawText)
        if (spokenText.isBlank()) return
        speakWithSensorVoiceAndroid(rawText, fingerprint)
    }

    private fun speakWithPiperVoice(rawText: String, fingerprint: String) {
        val textToSpeak = prepareFrenchSpeech(rawText)
        if (textToSpeak.isBlank()) return
        val styleSeed = fingerprintHexValue(fingerprint, 8, 8) % 5
        val pitchSeed = fingerprintHexValue(fingerprint, 6, 8)
        val rateSeed = fingerprintHexValue(fingerprint, 7, 8)
        val (speed, pitch) = when (styleSeed) {
            0 -> 0.88f + rateSeed / 15f * 0.08f to (0.90f + pitchSeed / 15f * 0.08f) // whisper
            1 -> 0.92f + rateSeed / 15f * 0.08f to (0.84f + pitchSeed / 15f * 0.08f) // low
            2 -> 0.96f + rateSeed / 15f * 0.10f to (1.08f + pitchSeed / 15f * 0.08f) // airy
            3 -> 0.84f + rateSeed / 15f * 0.08f to (0.94f + pitchSeed / 15f * 0.12f) // slow
            else -> 0.96f + rateSeed / 15f * 0.10f to (0.96f + pitchSeed / 15f * 0.08f)
        }
        val whisper = styleSeed == 0
        val piper = piperVoiceEngine ?: PiperFrenchVoiceEngine(this).also { piperVoiceEngine = it }
        piper.stop()
        neuralVoiceEngine?.stop()
        speechEngine?.stop()
        neuralSpeechThread?.interrupt()
        neuralSpeechThread = Thread {
            try {
                val transform: ((FloatArray) -> FloatArray)? = if (whisper) {
                    val processor = neuralVoiceEngine ?: NeuralVoiceEngine(this).also { neuralVoiceEngine = it }
                    val renderer: (FloatArray) -> FloatArray = { samples: FloatArray ->
                        processor.spectralWhisper(samples)
                    }
                    renderer
                } else null
                piper.speak(textToSpeak, speed, pitch, whisper, transform)
            } catch (e: Exception) {
                Log.e("ECHOS_PIPER", "Synthèse Piper impossible", e)
                runOnUiThread {
                    toast("Piper a rencontré une erreur · retour au moteur vocal de secours.")
                    speakWithSensorVoiceAndroid(rawText, fingerprint)
                }
            }
        }.also { it.start() }
    }

    private fun speakWithSensorVoiceAndroid(rawText: String, fingerprint: String) {
        if (!speechReady) return
        val engine = speechEngine ?: return
        val spokenText = prepareFrenchSpeech(rawText)
        if (spokenText.isBlank()) return
        try {
            val question = spokenText.endsWith("?")
            val styleSeed = fingerprintHexValue(fingerprint, 8, 8)
            if (dynamicVoicesEnabled && dynamicVoices.isNotEmpty()) {
                // Même empreinte = même voix et même profil vocal (dont chuchotement).
                val voiceSeed = fingerprintHexValue(fingerprint, 4, 0) * 16 +
                    fingerprintHexValue(fingerprint, 5, 0)
                val pitchSeed = fingerprintHexValue(fingerprint, 6, 8)
                val rateSeed = fingerprintHexValue(fingerprint, 7, 8)
                engine.voice = dynamicVoices[voiceSeed % dynamicVoices.size]
                when (styleSeed % 5) {
                    0 -> { // Chuchotement simulé
                        engine.setPitch(0.88f + (pitchSeed / 15f) * 0.08f + if (question) 0.06f else 0f)
                        engine.setSpeechRate(0.78f + (rateSeed / 15f) * 0.08f)
                    }
                    1 -> { // Grave
                        engine.setPitch(0.78f + (pitchSeed / 15f) * 0.10f + if (question) 0.06f else 0f)
                        engine.setSpeechRate(0.86f + (rateSeed / 15f) * 0.08f)
                    }
                    2 -> { // Aérien, plus aigu
                        engine.setPitch(1.10f + (pitchSeed / 15f) * 0.16f + if (question) 0.06f else 0f)
                        engine.setSpeechRate(0.86f + (rateSeed / 15f) * 0.12f)
                    }
                    3 -> { // Ralenti / instable
                        engine.setPitch(0.92f + (pitchSeed / 15f) * 0.18f + if (question) 0.06f else 0f)
                        engine.setSpeechRate(0.82f + (rateSeed / 15f) * 0.16f)
                    }
                    else -> {
                        engine.setPitch(0.94f + (pitchSeed / 15f) * 0.12f + if (question) 0.06f else 0f)
                        engine.setSpeechRate(0.90f + (rateSeed / 15f) * 0.16f)
                    }
                }
            } else {
                defaultFrenchVoice?.let { engine.voice = it }
                engine.setPitch(if (question) 1.04f else 1.0f)
                engine.setSpeechRate(if (question) 0.88f else 0.92f)
            }
            // Le chuchotement est une variation intégrée à Dynamic Voice, jamais un mode séparé.
            val whisper = styleSeed % 5 == 0
            val params = Bundle().apply { putFloat("volume", if (whisper) 0.30f else 1.0f) }
            engine.speak(spokenText, TextToSpeech.QUEUE_FLUSH, params, "echos-${System.nanoTime()}")
        } catch (e: Exception) {
            Log.e("ECHOS_TTS", "Lecture du mot impossible : $rawText", e)
        }
    }

    private fun refreshSensorStatus() {
        if (!::sensorLabel.isInitialized) return
        val hasMag = magnetic != null || magneticUncalibrated != null
        val hasFallback = accelerometer != null || accelerometerUncalibrated != null || gyroscope != null || gyroscopeUncalibrated != null
        sensorLabel.text = "Magnétomètre : " + if (hasMag) "disponible" else "absent"
        sensorLabel.append("\nProximité : " + if (proximity != null) "disponible" else "absent")
        sensorLabel.append("\nLuminosité : " + if (lightSensor != null) "disponible" else "absent")
        sensorLabel.append("\nPression : " + if (pressureSensor != null) "disponible" else "absent")
        sensorLabel.append("\nHumidité : " + if (humiditySensor != null) "disponible" else "absent")
        sensorLabel.append("\nTempérature ambiante : " + if (ambientTemperatureSensor != null) "disponible" else "absent")
        sensorLabel.append("\nAccéléromètre : " + if (accelerometer != null || accelerometerUncalibrated != null) "disponible (signature filtrée)" else "absent")
        sensorLabel.append("\nGyroscope : " + if (gyroscope != null || gyroscopeUncalibrated != null) "disponible (signature filtrée)" else "absent")
        currentMode = when (engineMode) {
            "NECROMETER" -> if (hasMag) "PROFIL NÉCROMETER · MAGNÉTIQUE" else "NÉCESSITE UN MAGNÉTOMÈTRE"
            "SPIRIT_TALKER" -> if (hasMag || hasFallback) "PROFIL SPIRIT TALKER · MULTI-CAPTEURS" else "INDISPONIBLE"
            else -> when {
                hasMag -> "MAGNÉTIQUE"
                hasFallback -> "SIGNATURES GHOSTTUBE · MAGNÉTIQUE + INERTIELLE"
                else -> "INDISPONIBLE"
            }
        }
        statusView.text = when (engineMode) {
            "NECROMETER" -> if (hasMag) "Profil magnétique prêt · calibration facultative" else "Ce profil nécessite un magnétomètre"
            "SPIRIT_TALKER" -> if (hasMag || hasFallback) "Profil multi-capteurs prêt" else "Aucun capteur compatible"
            else -> when {
                hasMag && calibrated -> "Magnétomètre prêt · calibration enregistrée"
                hasMag -> "Magnétomètre prêt · calibration facultative"
                hasFallback -> "Capteurs prêts · signatures numériques magnétique, accéléromètre et gyroscope"
                else -> "Aucun capteur environnemental compatible"
            }
        }
        statusView.setTextColor(if (hasMag || hasFallback) orange else red)
        fieldView.text = if (hasMag) "%.1f µT".format(Locale.FRANCE, magneticMagnitude) else "MODE ALTERNATIF"
    }

    // GhostTube utilise un HandlerThread distinct par capteur et un délai de 2.
    // Les capteurs ne sont abonnés que pendant l'écoute.
    private fun startGhostTubeSensorListeners(): Int {
        stopGhostTubeSensorListeners()

        // GhostTube 6.2.5 écoute les trois familles de capteurs en même temps.
        // Chaque capteur possède son HandlerThread et utilise le délai Android 2.
        val magSensor = magnetic ?: magneticUncalibrated
        if (magSensor != null) {
            magneticThread = HandlerThread("MagnetometerSensorThread").apply { start() }
            if (sensors.registerListener(this, magSensor, 2, Handler(magneticThread!!.looper))) {
                registeredSensorTypes.add(magSensor.type)
            } else {
                magneticThread?.quitSafely()
                magneticThread = null
            }
        }

        val accelSensor = accelerometer ?: accelerometerUncalibrated
        if (engineMode != "NECROMETER" && accelSensor != null) {
            accelerometerThread = HandlerThread("AccelerometerThread").apply { start() }
            if (sensors.registerListener(this, accelSensor, 2, Handler(accelerometerThread!!.looper))) {
                registeredSensorTypes.add(accelSensor.type)
            } else {
                accelerometerThread?.quitSafely()
                accelerometerThread = null
            }
        }

        val gyroSensor = gyroscope ?: gyroscopeUncalibrated
        if (engineMode != "NECROMETER" && gyroSensor != null) {
            gyroscopeThread = HandlerThread("GyroscopeThread").apply { start() }
            if (sensors.registerListener(this, gyroSensor, 2, Handler(gyroscopeThread!!.looper))) {
                registeredSensorTypes.add(gyroSensor.type)
            } else {
                gyroscopeThread?.quitSafely()
                gyroscopeThread = null
            }
        }
        return registeredSensorTypes.size
    }

    private fun stopGhostTubeSensorListeners() {
        sensors.unregisterListener(this)
        registeredSensorTypes.clear()
        magneticThread?.quitSafely()
        accelerometerThread?.quitSafely()
        gyroscopeThread?.quitSafely()
        proximityThread?.quitSafely()
        motionThread?.quitSafely()
        magneticThread = null
        accelerometerThread = null
        gyroscopeThread = null
        proximityThread = null
        motionThread = null
    }

    override fun onResume() {
        super.onResume()
        if (sessionActive || calibrating) startGhostTubeSensorListeners()
    }

    override fun onPause() {
        stopGhostTubeSensorListeners()
        sessionActive = false
        if (::sessionButton.isInitialized) sessionButton.text = "DÉMARRER LA SESSION"
        super.onPause()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(event: SensorEvent) {
        val v = event.values
        when (event.sensor.type) {
            Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED -> {
                // GhostTube lit directement les trois valeurs brutes du capteur,
                // y compris lorsque le capteur est de type non calibré (14).
                val x = v[0]
                val y = v[1]
                val z = v[2]
                val preciseMagnitude = sqrt(x.toDouble()*x + y.toDouble()*y + z.toDouble()*z)
                magneticMagnitude = preciseMagnitude.toFloat()
                magneticDelta = if (baseline > 0f) abs(preciseMagnitude - baseline.toDouble()).toFloat() else 0f
                if (calibrating) collectCalibration(magneticMagnitude, doubleArrayOf(x.toDouble(), y.toDouble(), z.toDouble()))
                else if (sessionActive) processMagneticSignature(x.toDouble(), y.toDouble(), z.toDouble(), preciseMagnitude)
                // Les callbacks capteurs tournent sur des HandlerThreads :
                // toute mise à jour des vues doit être exécutée sur le thread UI.
                // Cap sensor-driven UI refreshes at 4 Hz. Posting one UI task for
                // every hardware sample (often 50–100 Hz) starved touch handling.
                val uiNow = android.os.SystemClock.elapsedRealtime()
                if (::fieldView.isInitialized && uiNow - lastSensorUiUpdateAt >= 250L) {
                    lastSensorUiUpdateAt = uiNow
                    val magnitudeText = "%.1f µT".format(Locale.FRANCE, magneticMagnitude)
                    val deltaText = "Variation depuis calibration : %.2f µT".format(Locale.FRANCE, magneticDelta)
                    runOnUiThread {
                        if (::fieldView.isInitialized) fieldView.text = magnitudeText
                        if (::deltaView.isInitialized) deltaView.text = deltaText
                    }
                }
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val norm = sqrt(v[0].toDouble()*v[0] + v[1].toDouble()*v[1] + v[2].toDouble()*v[2])
                accelerationMagnitude = norm.toFloat()
                if (calibrating && magnetic == null && magneticUncalibrated == null) collectCalibration(accelerationMagnitude)

            }
            Sensor.TYPE_ACCELEROMETER, 35 -> {
                // SensorEvent fournit des Float. GhostTube construit sa norme à partir
                // des composantes capteur natives avant conversion pour sqrt :
                // conserver l'arrondi Float évite de changer les décimales-signatures.
                // GhostTube convertit chaque Float SensorEvent en Double AVANT
                // les multiplications. Une norme calculée en Float change les décimales
                // et donc l'empreinte numérique, même pour le même relevé matériel.
                val ax = v[0].toDouble()
                val ay = v[1].toDouble()
                val az = v[2].toDouble()
                val magnitude = sqrt(ax * ax + ay * ay + az * az)
                accelerationMagnitude = magnitude.toFloat()
                if (sessionActive && engineMode != "NECROMETER") processInertialSignature(event.sensor.type, magnitude)

            }
            Sensor.TYPE_GYROSCOPE, 16 -> {
                // Même branche inertielle que GhostTube : norme brute du gyroscope,
                // sans déclencheur fondé sur la détection d'une secousse.
                val gx = v[0].toDouble()
                val gy = v[1].toDouble()
                val gz = v[2].toDouble()
                val rotationMagnitude = sqrt(gx * gx + gy * gy + gz * gz)
                if (sessionActive && engineMode != "NECROMETER") processInertialSignature(event.sensor.type, rotationMagnitude)

            }
            Sensor.TYPE_PROXIMITY -> {
                // Proximité exclue : couvrir le capteur en manipulant le téléphone
                // ne doit pas produire de mot.
            }
            Sensor.TYPE_LIGHT -> {
                // Luminosité exclue : orienter ou déplacer le téléphone ne doit pas produire de mot.
            }
            Sensor.TYPE_PRESSURE, Sensor.TYPE_RELATIVE_HUMIDITY, Sensor.TYPE_AMBIENT_TEMPERATURE -> {
                // Ces capteurs ne sont pas utilisés par le moteur de mots GhostTube.
            }
        }
    }

    private fun startCalibration() {
        if (magnetic == null && magneticUncalibrated == null) {
            toast("Calibration magnétique indisponible : le mode alternatif fonctionne automatiquement sans calibration.")
            return
        }
        calibrationValues.clear()
        magneticCalibrationSamples.clear()
        calibratedMagneticNorth = null
        calibrating = true
        calibrated = false
        sessionActive = false
        stopGhostTubeSensorListeners()
        if (startGhostTubeSensorListeners() == 0) {
            calibrating = false
            toast("Android n'a pas pu activer les capteurs détectés.")
            statusView.text = "ÉCHEC D'ACTIVATION DES CAPTEURS"
            statusView.setTextColor(red)
            return
        }
        sessionButton.text = "DÉMARRER LA SESSION"
        statusView.text = "CALIBRATION EN COURS · GARDE LE TÉLÉPHONE IMMOBILE"
        statusView.setTextColor(orange)
        addHistory("Calibration démarrée")
    }

    // Les callbacks des capteurs peuvent arriver depuis plusieurs HandlerThreads.
    // L'accès à la liste est synchronisé et toute mise à jour UI passe par le thread principal.
    @Synchronized
    private fun collectCalibration(value: Float, magneticVector: DoubleArray? = null) {
        if (!calibrating || !value.isFinite()) return
        if (magneticVector != null && magneticVector.size == 3 && magneticVector.all { it.isFinite() }) {
            magneticCalibrationSamples.add(magneticVector.copyOf())
        }
        calibrationValues.add(value)
        val count = calibrationValues.size
        if (count >= 150) {
            // Verrouille immédiatement la collecte pour éviter plusieurs fins simultanées.
            calibrating = false
            runOnUiThread { finishCalibration() }
        } else if (count % 25 == 0) {
            runOnUiThread {
                if (calibrating) statusView.text = "Calibration · $count/150 mesures"
            }
        }
    }

    // Appelée exclusivement sur le thread UI.
    private fun finishCalibration() {
        if (calibrationValues.size < 150 || calibrated) return
        val sorted = calibrationValues.sorted()
        baseline = sorted[sorted.size / 2]
        val deviations = sorted.map { abs(it - baseline) }.sorted()
        noiseFloor = (deviations[deviations.size / 2] * 1.4826f).coerceAtLeast(0.015f)
        val vectorSamples = magneticCalibrationSamples
        calibratedMagneticNorth = if (vectorSamples.size >= 150) {
            DoubleArray(3) { axis ->
                vectorSamples.map { it[axis] }.sorted()[vectorSamples.size / 2]
            }
        } else null
        calibrated = true
        stopGhostTubeSensorListeners()
        val preferences = getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
            .putFloat("baseline", baseline).putFloat("noise_floor", noiseFloor).putBoolean("calibrated", true)
        val north = calibratedMagneticNorth
        if (north != null) {
            preferences.putFloat("magnetic_north_x", north[0].toFloat())
                .putFloat("magnetic_north_y", north[1].toFloat())
                .putFloat("magnetic_north_z", north[2].toFloat())
        } else {
            preferences.remove("magnetic_north_x").remove("magnetic_north_y").remove("magnetic_north_z")
        }
        preferences.apply()
        statusView.text = "CALIBRATION TERMINÉE · ${calibrationValues.size} MESURES"
        statusView.setTextColor(accent)
        addHistory("Calibration terminée · référence %.2f".format(Locale.FRANCE, baseline))
    }

    private fun toggleSession() {
        if (sessionActive) {
            sessionActive = false
            stopGhostTubeSensorListeners()
            sessionButton.text = "DÉMARRER LA SESSION"
            statusView.text = "Session arrêtée"
            statusView.setTextColor(muted)
            addHistory("Session arrêtée")
            return
        }
        val hasMagnetometer = magnetic != null || magneticUncalibrated != null
        val hasEnvironmentalFallback = engineMode != "NECROMETER" && (accelerometer != null || accelerometerUncalibrated != null || gyroscope != null || gyroscopeUncalibrated != null)
        if ((engineMode == "NECROMETER" && !hasMagnetometer) || (!hasMagnetometer && !hasEnvironmentalFallback)) {
            toast("Aucun magnétomètre, accéléromètre ou gyroscope compatible n'est disponible.")
            return
        }
        // La calibration est facultative : les signatures sont calculées depuis les valeurs brutes.
        if (baseEntries.isEmpty()) {
            toast("Le dictionnaire n'a pas pu être chargé.")
            return
        }
        sessionActive = true
        nextWordAt = 0L
        val calibratedNorth = calibratedMagneticNorth
        magneticReference = if (calibrated && calibratedNorth != null) baseline.toDouble() else Double.NaN
        magneticReferenceVector = if (calibrated && calibratedNorth != null) calibratedNorth.copyOf() else null
        magneticCandidateSamples = 0
        magneticCandidateSince = 0L
        lastMagneticEventAt = 0L
        motionTriggerActive.clear()
        motionReferenceMagnitude.clear()
        lastProximityNear = null
        fallbackLastProximityNear = null
        fallbackLastValues.clear()
        lastMotionMagnitudes.clear()
        lastMotionSignatureAt = 0L
        gravityInitialized = false
        motionSamples.clear()
        motionStableSince.clear()
        shuffledWordIndexes = (0 until activeWordPool().size).toMutableList()
        java.util.Collections.shuffle(shuffledWordIndexes)
        if (startGhostTubeSensorListeners() == 0) {
            sessionActive = false
            toast("Android n'a pas pu activer les capteurs détectés.")
            statusView.text = "ÉCHEC D'ACTIVATION DES CAPTEURS"
            statusView.setTextColor(red)
            return
        }
        sessionButton.text = "ARRÊTER LA SESSION"
        statusView.text = "SESSION ACTIVE · ANALYSE DES SIGNATURES"
        statusView.setTextColor(accent)
        addHistory("Session démarrée · mode $currentMode")
    }

    // Moteur de signature reconstruit à partir du code décompilé de GhostTube 6.2.5
    // (gv0.d / ep1.b). Les fonctions UI, dictionnaire et synchronisation restent ECHOS.
    private fun sensorFraction(value: Double): String {
        if (!value.isFinite()) return ""
        val decimal = BigDecimal(abs(value).toString()).toPlainString()
        return decimal.substringAfter(".", "")
    }

    private fun signatureDigits(vararg values: Double): String {
        // Signature capteur déterministe, construite à partir des mesures
        // quantifiées (centièmes d'unité). Contrairement à l'ancienne version,
        // les valeurs entières et les signes ne sont pas perdus : on ne lit
        // plus uniquement les décimales d'un nombre déjà arrondi en entier.
        val signatureSpace = 1_000_000L
        var signature = 0L
        values.forEachIndexed { index, value ->
            if (value.isFinite()) {
                val quantized = BigDecimal.valueOf(value)
                    .movePointRight(2)
                    .setScale(0, java.math.RoundingMode.HALF_UP)
                    .toLong()
                val normalized = Math.floorMod(quantized, signatureSpace)
                signature = (signature * 31L + normalized + (index + 1L) * 7_919L) % signatureSpace
            }
        }
        return signature.toString().padStart(6, '0')
    }

    @Synchronized
    private fun processMagneticSignature(x: Double, y: Double, z: Double, magnitude: Double) {
        if (!magnitude.isFinite() || !x.isFinite() || !y.isFinite() || !z.isFinite()) return

        val now = System.currentTimeMillis()
        // GhostTube partage le même verrou temporel entre magnétomètre,
        // accéléromètre et gyroscope : D est une échéance, avec 1 seconde de marge.
        if (now - nextWordAt < 1_000L) return
        val pool = activeWordPool()
        if (pool.isEmpty()) return

        val sensitivityValue = if (engineMode == "GHOSTTUBE") GHOSTTUBE_FIXED_COEFFICIENT else sensitivity.coerceIn(0f, 1f)
        val decimal = decimalSignatureDigits(magnitude) ?: return
        // gv0.d(): partie décimale, suppression des trois premiers chiffres,
        // répétition jusqu'à plus de 20 chiffres, puis lecture des 20 premiers.
        val digits = repeatDigits(decimal.drop(3), 21)?.take(20) ?: return
        // GhostTube : width = digits de (tailleDuPool * 10000) - 1.
        // Le nombre encodé est lu sur les premiers chiffres, puis le reste
        // modulo 10000 sert de filtre de déclenchement (B = sensibilité).
        val indexWidth = (pool.size * 10_000).toString().length - 1
        if (indexWidth <= 0 || indexWidth > digits.length) return

        val encoded = digits.take(indexWidth).toLongOrNull() ?: return
        val remainder = encoded % 10_000L
        val tolerance = 10L + (sensitivityValue * 90f).toInt()
        if (remainder != 0L && remainder > tolerance) return

        val index = ((encoded - remainder) / 10_000L).toInt()
        // GhostTube exclut l'index zéro. L'index égal à size passe le filtre
        // source, mais ep1.b(size) renvoie null : on conserve ce cas sans mot.
        if (index !in 1..pool.size) return

        val entry = orderedEntry(pool, index)
        lastMagneticEventAt = now
        lastMagneticSignature = digits
        magneticReference = magnitude
        magneticReferenceVector = doubleArrayOf(x, y, z)
        magneticDelta = if (baseline > 0f) abs(magnitude - baseline.toDouble()).toFloat() else 0f

        val maxDelaySeconds = ((1f - sensitivityValue) * 120f + 70f).toInt()
        nextWordAt = now + Random.nextLong(10L, maxDelaySeconds.toLong()) * 1_000L
        if (entry != null) {
            emitWord(entry, "signature magnétique $engineMode · code $digits · index $index", digits)
        }
    }

    private fun decimalSignatureDigits(value: Double): String? {
        if (!value.isFinite()) return null
        val decimal = BigDecimal.valueOf(abs(value)).toPlainString().substringAfter(".", "")
        return decimal.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    }

    private fun repeatDigits(value: String, minimumLength: Int): String? {
        if (value.isEmpty()) return null
        val result = StringBuilder(value)
        while (result.length < minimumLength) result.append(value)
        return result.toString()
    }

    @Synchronized
    private fun processInertialSignature(sensorType: Int, magnitude: Double) {
        if (!sessionActive || !magnitude.isFinite()) return
        val now = System.currentTimeMillis()
        if (now - nextWordAt < 1_000L) return
        val pool = activeWordPool()
        if (pool.isEmpty()) return

        // Reproduction de la branche accéléromètre/gyroscope de gv0.d():
        // magnitude brute, décimales répétées, rotation des trois premiers
        // chiffres, filtre sur les quatre premiers chiffres et index dictionnaire.
        val decimal = decimalSignatureDigits(magnitude) ?: return
        val signature = repeatDigits(decimal, 20)?.take(20) ?: return
        val rotated = signature.substring(3) + signature.substring(0, 3)
        val gate = rotated.substring(0, 4).toIntOrNull() ?: return
        val sensitivityValue = if (engineMode == "GHOSTTUBE") GHOSTTUBE_FIXED_COEFFICIENT else sensitivity.coerceIn(0f, 1f)
        val tolerance = (sensitivityValue * 30f).toInt() + 1

        if (gate <= tolerance || gate >= 10_000 - tolerance) {
            // Reproduction fidèle de gv0.d() : l'index est lu dans la liste
            // mélangée, puis le délai D n'est avancé QUE si ep1.b(index)
            // retourne effectivement un mot. Un filtre accepté avec index
            // invalide ne bloque donc pas les mesures suivantes.
            val indexWidth = kotlin.math.log10(pool.size.toDouble()).toInt()
            if (indexWidth > 0 && 5 + indexWidth <= rotated.length) {
                val index = rotated.substring(5, 5 + indexWidth).toIntOrNull()
                val entry = index?.let { orderedEntry(pool, it) }
                if (entry != null) {
                    emitWord(
                        entry,
                        "signature numérique inertielle $engineMode · capteur $sensorType · code $rotated · filtre $gate · index $index",
                        rotated
                    )
                    val maxDelaySeconds = (((1f - sensitivityValue) * 45f + 1f).toInt()) + 10
                    nextWordAt = now + Random.nextLong(10L, maxDelaySeconds.toLong()) * 1_000L
                }
            }

            // GhostTube mélange la liste après chaque filtre accepté,
            // y compris lorsque l'index ne renvoie aucun mot.
            java.util.Collections.shuffle(shuffledWordIndexes)
        }
    }

    private fun ensureSensorOrder(size: Int) {
        if (shuffledWordIndexes.size != size) shuffledWordIndexes = (0 until size).toMutableList()
    }

    private fun orderedEntry(pool: List<WordEntry>, index: Int): WordEntry? {
        ensureSensorOrder(pool.size)
        return shuffledWordIndexes.getOrNull(index)?.let { pool.getOrNull(it) }
    }

    // Ancienne sélection conservée pour compatibilité avec les appels historiques.
    private fun selectBalancedEntry(pool: List<WordEntry>, sensorSeed: Int): WordEntry? {
        if (pool.isEmpty()) return null
        val groups = pool.groupBy { it.category }.toSortedMap().values.toList()
        if (groups.isEmpty()) return null
        val categoryIndex = Math.floorMod(sensorSeed, groups.size)
        val selectedCategory = groups[categoryIndex]
        val mixedSeed = sensorSeed * 31 + (sensorSeed ushr 16) + 0x9E3779B9.toInt()
        val wordIndex = Math.floorMod(mixedSeed, selectedCategory.size)
        return selectedCategory.getOrNull(wordIndex)
    }

    private fun activeWordPool(): List<WordEntry> {
        // Dictionnaire moteur fixe : la correspondance signature -> index ne doit
        // jamais dépendre des catégories visibles ni des mots personnalisés.
        // GhostTube conserve son propre tableau de mots et son ordre de sélection ;
        // les filtres d'interface ne reconstruisent pas ce tableau à chaque session.
        // Les entrées personnalisées restent disponibles dans leur écran dédié,
        // mais ne décalent jamais les index des signatures des capteurs.
        // GhostTube développe chaque entrée selon son multiplicateur de dictionnaire
        // avant de mélanger les index. Conserver les répétitions est indispensable :
        // elles modifient la taille du pool et la correspondance empreinte -> index.
        val source = if (dictionaryMode == "GHOSTTUBE") ghostTubeEntries else baseEntries + customEntries
        return source.filter { it.text.isNotBlank() }.flatMap { entry ->
            List(entry.weight.coerceAtLeast(1)) { entry }
        }
    }

    private fun emitWord(entry: WordEntry, reason: String, fingerprint: String) {
        runOnUiThread {
            if (::wordView.isInitialized) {
                wordView.text = entry.text.lowercase(Locale.ROOT)
                wordView.setTextColor(white)
                wordView.animate().cancel()
                wordView.alpha = 0.35f
                wordView.animate().alpha(1f).setDuration(260L).start()
            }
            addHistory("Mot : ${entry.text.lowercase(Locale.ROOT)} · ${entry.category} · $reason")
            vibrate()
            speakWithSensorVoice(entry.text.lowercase(Locale.ROOT), fingerprint)
        }
    }

    private fun chooseCategories() {
        val names = (baseEntries.map { it.category }.distinct() + customCategories).distinct().sorted()
        val checks = names.map { name ->
            CheckBox(this).apply {
                text = name
                setTextColor(white)
                isChecked = name in activeCategories
                setPadding(dp(16), dp(7), dp(16), dp(7))
            }
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; checks.forEach { addView(it) } }
        AlertDialog.Builder(this).setTitle("Catégories du dictionnaire")
            .setView(ScrollView(this).apply { addView(list) })
            .setPositiveButton("Appliquer") { _, _ ->
                activeCategories.clear()
                checks.filter { it.isChecked }.forEach { activeCategories.add(it.text.toString()) }
                if (activeCategories.isEmpty()) {
                    activeCategories.addAll(baseEntries.map { it.category }.distinct())
                    toast("Au moins une catégorie doit rester active.")
                }
                savePreferences()
                categoriesButton.text = "${activeCategories.size} catégories actives"
            }.setNegativeButton("Annuler", null).show()
    }

    private fun showDictionary() {
        val dialog = AlertDialog.Builder(this).setTitle("Dictionnaire · ${baseEntries.size + customEntries.size} entrées").create()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setBackgroundColor(bg)
        }
        val search = EditText(this).apply {
            hint = "Rechercher un mot ou une phrase…"
            setSingleLine(true)
            setTextColor(white)
            setHintTextColor(muted)
            background = rounded(panel2, 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val spinner = Spinner(this)
        val cats = listOf("Toutes les catégories") + (baseEntries.map { it.category }.distinct() + customCategories).distinct().sorted()
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, cats)
        val count = text("", 10, muted)
        val list = TextView(this).apply {
            setTextColor(white)
            textSize = 13f
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val scroller = ScrollView(this).apply { addView(list) }
        fun render() {
            val q = search.text.toString().trim().lowercase(Locale.FRANCE)
            val cat = spinner.selectedItem?.toString() ?: cats[0]
            val filtered = (baseEntries + customEntries).filter {
                (cat == cats[0] || it.category == cat) && (q.isEmpty() || it.text.lowercase(Locale.FRANCE).contains(q))
            }
            count.text = "${filtered.size} entrée(s) affichée(s)"
            list.text = filtered.joinToString("\n") { "• ${it.text.lowercase(Locale.ROOT)}   —   ${it.category}" }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, countOld: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, countNew: Int) { render() }
            override fun afterTextChanged(s: Editable?) {}
        })
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) {}
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { render() }
        }
        root.addView(search, match())
        root.addView(spinner, match())
        root.addView(count)
        root.addView(scroller, LinearLayout.LayoutParams(-1, dp(390)))
        dialog.setView(root)
        dialog.setButton(AlertDialog.BUTTON_POSITIVE, "Fermer") { _, _ -> dialog.dismiss() }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent)
        render()
    }

    private fun refreshCustomWords() {
        if (!::customWordsContainer.isInitialized) return
        customWordsContainer.removeAllViews()
        if (customEntries.isEmpty()) {
            val empty = card()
            empty.addView(text("Aucun mot personnalisé pour le moment.\nAppuie sur + pour ajouter ton premier mot.", 13, muted))
            customWordsContainer.addView(empty)
            return
        }
        customEntries.forEachIndexed { index, entry ->
            val row = card()
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(text(entry.text, 15, white, true))
            info.addView(text(entry.category, 10, muted))
            line.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            val edit = TextView(this).apply {
                text = "✎"
                textSize = 20f
                setTextColor(accent)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener { editCustomWord(index) }
            }
            val delete = TextView(this).apply {
                text = "×"
                textSize = 24f
                setTextColor(red)
                setPadding(dp(10), dp(6), dp(6), dp(6))
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity).setMessage("Supprimer « ${entry.text} » ?")
                        .setNegativeButton("Annuler", null)
                        .setPositiveButton("Supprimer") { _, _ ->
                            customEntries.removeAt(index)
                            saveCustomDictionary()
                            refreshCustomWords()
                        }.show()
                }
            }
            line.addView(edit); line.addView(delete)
            row.addView(line)
            customWordsContainer.addView(row)
            customWordsContainer.addView(space(7))
        }
    }

    private fun editCustomWord(index: Int) {
        val entry = customEntries.getOrNull(index) ?: return
        val input = EditText(this).apply { setText(entry.text); setTextColor(white); setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("Modifier le mot").setView(input)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Enregistrer") { _, _ ->
                val value = input.text.toString().trim().lowercase(Locale.ROOT)
                if (value.isNotBlank() && value.length <= 80) {
                    customEntries[index] = entry.copy(text = value)
                    saveCustomDictionary()
                    refreshCustomWords()
                }
            }.show()
    }

    private fun manageCustomDictionary() {
        val options = arrayOf("Ajouter une catégorie", "Ajouter un mot ou une phrase", "Consulter / supprimer mes mots")
        AlertDialog.Builder(this).setTitle("Dictionnaire personnel")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> promptText("Nouvelle catégorie", "Ex. : Famille") { value ->
                        val name = value.trim()
                        if (name.isNotEmpty() && name !in baseEntries.map { it.category } && name !in customCategories) {
                            customCategories.add(name)
                            activeCategories.add(name)
                            saveCustomDictionary()
                            savePreferences()
                            categoriesButton.text = "${activeCategories.size} catégories actives"
                        } else toast("Cette catégorie existe déjà.")
                    }
                    1 -> addCustomWord()
                    2 -> listCustomWords()
                }
            }.show()
    }

    private fun addCustomWord() {
        if (customCategories.isEmpty()) {
            customCategories.add("Personnalisés")
            activeCategories.add("Personnalisés")
            saveCustomDictionary()
            savePreferences()
        }
        val input = EditText(this).apply { hint = "Mot ou phrase"; setTextColor(white) }
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, customCategories.toList().sorted())
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(input)
            addView(spinner)
        }
        AlertDialog.Builder(this).setTitle("Ajouter au dictionnaire personnel").setView(box)
            .setPositiveButton("Enregistrer") { _, _ ->
                val value = input.text.toString().trim().lowercase(Locale.ROOT)
                val category = spinner.selectedItem?.toString() ?: return@setPositiveButton
                if (value.isNotBlank() && value.length <= 80 && customEntries.none { it.text.equals(value, true) }) {
                    customEntries.add(WordEntry(category, value.lowercase(Locale.ROOT), 1, true))
                    activeCategories.add(category)
                    saveCustomDictionary()
                    savePreferences()
                    refreshCustomWords()
                    toast("Entrée ajoutée.")
                } else toast("Entrée vide, trop longue ou déjà présente.")
            }.setNegativeButton("Annuler", null).show()
    }

    private fun listCustomWords() {
        if (customEntries.isEmpty()) {
            toast("Ton dictionnaire personnel est vide.")
            return
        }
        val labels = customEntries.map { "${it.text}  ·  ${it.category}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Mes entrées · toucher pour supprimer")
            .setItems(labels) { _, which ->
                val removed = customEntries.removeAt(which)
                saveCustomDictionary()
                toast("« ${removed.text} » supprimé.")
            }.setNegativeButton("Fermer", null).show()
    }

    private fun promptText(title: String, hintText: String, onSave: (String) -> Unit) {
        val input = EditText(this).apply { hint = hintText; setSingleLine(true); setTextColor(white) }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton("Créer") { _, _ -> onSave(input.text.toString()) }
            .setNegativeButton("Annuler", null).show()
    }

    private fun initializeFirebaseSync() {
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                Log.w("ECHOS_SYNC", "Firebase non configuré : google-services.json manquant.")
                return
            }
            firebaseAuth = FirebaseAuth.getInstance()
            firestore = FirebaseFirestore.getInstance()
            firebaseAuth?.addAuthStateListener { auth ->
                val user = auth.currentUser
                runOnUiThread { refreshAccountUi() }
                if (user == null) {
                    customSyncListener?.remove()
                    historySyncListener?.remove()
                    settingsSyncListener?.remove()
                    customSyncListener = null
                    historySyncListener = null
                    settingsSyncListener = null
                    customInitialSyncDone = false
                    settingsInitialSyncDone = false
                    syncStatusMessage = "Compte déconnecté · données conservées sur l'appareil"
                } else {
                    syncStatusMessage = "Connexion au cloud…"
                    attachCloudListeners(user.uid)
                    syncHistoryToCloud()
                }
            }
        } catch (e: Exception) {
            Log.e("ECHOS_SYNC", "Initialisation Firebase impossible", e)
        }
    }

    private fun refreshAccountUi() {
        if (!::accountStatusView.isInitialized) return
        val user = firebaseAuth?.currentUser
        if (user != null) {
            accountStatusView.text = "Connecté : ${user.displayName ?: user.email ?: "Compte Google"}\n$syncStatusMessage"
            googleSignInButton.isEnabled = false
            googleSignInButton.text = "COMPTE GOOGLE CONNECTÉ"
            signOutButton.isEnabled = true
        } else {
            val configured = firebaseAuth != null
            accountStatusView.text = if (configured) "Non connecté · connexion Google disponible" else
                "Firebase non configuré. Ajoute le fichier google-services.json du projet Firebase pour activer la connexion."
            googleSignInButton.isEnabled = configured
            googleSignInButton.text = "SE CONNECTER AVEC GOOGLE"
            signOutButton.isEnabled = false
        }
    }

    // Connexion Google via le sélecteur natif Google Play Services.
    // Ce flux ouvre explicitement l'écran de choix de compte, puis échange l'ID token avec Firebase.
    private fun startGoogleSignIn() {
        if (firebaseAuth == null) {
            toast("Firebase n'est pas initialisé. Vérifie google-services.json.")
            return
        }
        val webClientIdRes = resources.getIdentifier("default_web_client_id", "string", packageName)
        if (webClientIdRes == 0) {
            toast("Identifiant OAuth Web introuvable dans google-services.json.")
            return
        }
        googleSignInButton.isEnabled = false
        googleSignInButton.text = "OUVERTURE DE GOOGLE…"
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail().requestIdToken(getString(webClientIdRes)).build()
        val client = GoogleSignIn.getClient(this, options)
        // Clear stale cached sign-in state before opening the chooser.
        client.signOut().addOnCompleteListener {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(client.signInIntent, GOOGLE_SIGN_IN_REQUEST)
            } catch (e: Exception) {
                Log.e("ECHOS_SYNC", "Impossible d'ouvrir le sélecteur Google", e)
                toast("Impossible d'ouvrir Google : ${e.localizedMessage ?: e.javaClass.simpleName}")
                refreshAccountUi()
            }
        }
    }

    @Deprecated("Google Sign-In activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != GOOGLE_SIGN_IN_REQUEST) return
        // Google Play Services may use RESULT_CANCELED for failures too.
        // Always inspect the returned Intent to expose the real ApiException.
        if (data == null) {
            Log.w("ECHOS_SYNC", "Google returned no result Intent (resultCode=$resultCode)")
            toast("Google n'a renvoyé aucun résultat. Vérifie Google Play Services et OAuth.")
            refreshAccountUi()
            return
        }
        try {
            val account = GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException::class.java)
            val idToken = account.idToken
            if (idToken.isNullOrBlank()) {
                Log.e("ECHOS_SYNC", "Google n'a pas retourné d'ID token pour ${account.email}")
                toast("Google n'a pas fourni de jeton. Vérifie le client OAuth Web.")
                refreshAccountUi()
                return
            }
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            firebaseAuth?.signInWithCredential(credential)
                ?.addOnSuccessListener {
                    Log.i("ECHOS_SYNC", "Connexion Google/Firebase réussie : ${it.user?.uid}")
                    toast("Connexion Google réussie. Synchronisation activée.")
                    refreshAccountUi()
                }
                ?.addOnFailureListener { error ->
                    Log.e("ECHOS_SYNC", "Firebase a refusé le jeton Google", error)
                    toast("Échec Firebase : ${error.localizedMessage ?: error.javaClass.simpleName}")
                    refreshAccountUi()
                } ?: run {
                    toast("Firebase n'est plus disponible.")
                    refreshAccountUi()
                }
        } catch (e: ApiException) {
            Log.e("ECHOS_SYNC", "Google Sign-In statusCode=${e.statusCode}, resultCode=$resultCode", e)
            val detail = when (e.statusCode) {
                10 -> "Configuration OAuth incorrecte : package ou SHA-1 de cet APK."
                16 -> "Réauthentification refusée par Google. Vérifie la signature SHA-1 de l'APK et Google Play Services."
                12501 -> "Sélection Google annulée par l'utilisateur."
                else -> e.localizedMessage ?: "Erreur Google"
            }
            toast("Échec Google [${e.statusCode}] : $detail")
            refreshAccountUi()
        } catch (e: Exception) {
            Log.e("ECHOS_SYNC", "Erreur inattendue pendant la connexion Google", e)
            toast("Erreur Google : ${e.localizedMessage ?: e.javaClass.simpleName}")
            refreshAccountUi()
        }
    }

    private fun signOutGoogle() {
        firebaseAuth?.signOut()
        GoogleSignIn.getClient(this, GoogleSignInOptions.DEFAULT_SIGN_IN).signOut()
            .addOnCompleteListener {
                toast("Déconnecté. Les données locales sont conservées.")
                refreshAccountUi()
            }
    }

    private fun cloudUserDocument(uid: String) =
        firestore?.collection("users")?.document(uid)?.collection("echos")?.document("dictionary")

    private fun attachCloudListeners(uid: String) {
        val db = firestore ?: return
        customSyncListener?.remove()
        historySyncListener?.remove()
        settingsSyncListener?.remove()
        customInitialSyncDone = false
        settingsInitialSyncDone = false

        customSyncListener = cloudUserDocument(uid)?.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.e("ECHOS_SYNC", "Écoute dictionnaire", error)
                return@addSnapshotListener
            }
            if (snapshot == null) return@addSnapshotListener
            if (!snapshot.exists()) {
                syncCustomDictionaryToCloud()
                return@addSnapshotListener
            }
            val remoteEntries = (snapshot.get("entries") as? List<*>)?.mapNotNull { raw ->
                val item = raw as? Map<*, *> ?: return@mapNotNull null
                val category = item["category"] as? String ?: return@mapNotNull null
                val word = item["text"] as? String ?: return@mapNotNull null
                WordEntry(category, word.lowercase(Locale.ROOT), 1, true)
            } ?: emptyList()
            val remoteCategories = (snapshot.get("categories") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
            applyingRemoteSync = true
            if (!customInitialSyncDone) {
                val merged = (customEntries + remoteEntries).distinctBy { it.category.lowercase(Locale.ROOT) + "|" + it.text.lowercase(Locale.ROOT) }
                customEntries.clear()
                customEntries.addAll(merged)
                customCategories.addAll(remoteCategories)
                customInitialSyncDone = true
                saveCustomDictionary()
                refreshCustomWordsIfReady()
                applyingRemoteSync = false
                syncCustomDictionaryToCloud()
            } else {
                customEntries.clear()
                customEntries.addAll(remoteEntries)
                customCategories.clear()
                customCategories.addAll(remoteCategories)
                saveCustomDictionary()
                refreshCustomWordsIfReady()
                applyingRemoteSync = false
            }
        }

        settingsSyncListener = db.collection("users").document(uid).collection("echos").document("settings")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e("ECHOS_SYNC", "Écoute des réglages", error)
                    setSyncStatus("Erreur de lecture cloud : ${error.localizedMessage ?: "accès refusé"}")
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (!snapshot.exists()) {
                    settingsInitialSyncDone = true
                    syncPreferencesToCloud()
                    return@addSnapshotListener
                }
                val remoteUpdatedAt = snapshot.getLong("updatedAt") ?: 0L
                val localUpdatedAt = getSharedPreferences("echos_preferences", MODE_PRIVATE).getLong("preferences_updated_at", 0L)
                if (!settingsInitialSyncDone && localUpdatedAt > remoteUpdatedAt) {
                    settingsInitialSyncDone = true
                    syncPreferencesToCloud()
                    return@addSnapshotListener
                }
                settingsInitialSyncDone = true
                applyingRemoteSync = true
                sensitivity = if (engineMode == "GHOSTTUBE") GHOSTTUBE_FIXED_COEFFICIENT
                    else (snapshot.getDouble("sensitivity")?.toFloat() ?: sensitivity).coerceIn(0f, 1f)
                dictionaryMode = snapshot.getString("dictionaryMode") ?: dictionaryMode
                baseline = snapshot.getDouble("baseline")?.toFloat() ?: baseline
                noiseFloor = snapshot.getDouble("noiseFloor")?.toFloat() ?: noiseFloor
                calibrated = snapshot.getBoolean("calibrated") ?: calibrated
                val neuralVoiceSelected = snapshot.getString("neuralVoiceSelected")
                if (!neuralVoiceSelected.isNullOrBlank()) {
                    getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
                        .putString("neural_voice_selected", neuralVoiceSelected).apply()
                }
                val remoteCategories = (snapshot.get("activeCategories") as? List<*>)?.filterIsInstance<String>()
                if (remoteCategories != null) {
                    activeCategories.clear()
                    activeCategories.addAll(remoteCategories)
                }
                getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
                    .putFloat("sensitivity", sensitivity)
                    .putString("dictionary_mode", dictionaryMode)
                    .putFloat("baseline", baseline)
                    .putFloat("noise_floor", noiseFloor)
                    .putBoolean("calibrated", calibrated)
                    .putBoolean("dynamic_voices_enabled", dynamicVoicesEnabled)
                    .putString("neural_voice_selected", neuralVoiceSelected ?: getSharedPreferences("echos_preferences", MODE_PRIVATE).getString("neural_voice_selected", "supertonic_fr_0"))
                    .putString("active_categories", activeCategories.joinToString("\n"))
                    .putLong("preferences_updated_at", remoteUpdatedAt)
                    .apply()
                applyingRemoteSync = false
                if (::sensitivityLabel.isInitialized) updateSensitivityLabel()
                if (::categoriesButton.isInitialized) categoriesButton.text = "${activeCategories.size} catégories actives"
                setSyncStatus("Réglages synchronisés")
            }

        historySyncListener = db.collection("users").document(uid).collection("echos_history")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e("ECHOS_SYNC", "Écoute historique", error)
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                snapshot.documents.forEach { historyCloudSyncedIds.add(it.id) }
                val remote = snapshot.documents.mapNotNull { it.getString("line") }
                if (remote.isNotEmpty()) {
                    applyingRemoteSync = true
                    val merged = (history + remote).distinct()
                    history.clear()
                    history.addAll(merged.sortedByDescending { historySortKey(it) })
                    getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
                        .putString("history", history.joinToString("\n")).apply()
                    refreshHistory()
                    applyingRemoteSync = false
                }
                // Upload only local entries that are not already present remotely.
                syncHistoryToCloud()
            }
    }

    private fun refreshCustomWordsIfReady() {
        if (::customWordsContainer.isInitialized) refreshCustomWords()
    }

    private fun historySortKey(line: String): Long {
        val dateText = line.substringBefore(" · ")
        return runCatching { SimpleDateFormat("dd/MM/yyyy, HH:mm:ss", Locale.FRANCE).parse(dateText)?.time ?: 0L }.getOrDefault(0L)
    }

    private fun stableDocumentId(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun syncCustomDictionaryToCloud() {
        val user = firebaseAuth?.currentUser ?: return
        val doc = cloudUserDocument(user.uid) ?: return
        val entries = customEntries.map { mapOf("category" to it.category, "text" to it.text) }
        val payload = mapOf(
            "entries" to entries,
            "categories" to customCategories.toList(),
            "updatedAt" to System.currentTimeMillis()
        )
        doc.set(payload, SetOptions.merge())
            .addOnSuccessListener { setSyncStatus("Dictionnaire sauvegardé") }
            .addOnFailureListener {
                Log.e("ECHOS_SYNC", "Envoi dictionnaire", it)
                setSyncStatus("Échec sauvegarde dictionnaire : ${it.localizedMessage ?: "vérifie les règles Firestore"}")
            }
    }

    private fun clearHistoryEverywhere() {
        history.clear()
        applyingRemoteSync = true
        getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
            .putString("history", "").apply()
        applyingRemoteSync = false
        refreshHistory()
        val user = firebaseAuth?.currentUser ?: return
        val collection = firestore?.collection("users")?.document(user.uid)?.collection("echos_history") ?: return
        collection.get().addOnSuccessListener { snapshot ->
            val batches = snapshot.documents.chunked(450)
            batches.forEach { docs ->
                val batch = firestore?.batch() ?: return@forEach
                docs.forEach { batch.delete(it.reference) }
                batch.commit()
            }
        }.addOnFailureListener { Log.e("ECHOS_SYNC", "Suppression historique cloud", it) }
    }

    private fun syncHistoryToCloud() {
        val user = firebaseAuth?.currentUser ?: return
        val db = firestore ?: return
        val collection = db.collection("users").document(user.uid).collection("echos_history")
        history.forEach { line ->
            val id = stableDocumentId(line)
            if (id in historyCloudSyncedIds || !historyCloudPendingIds.add(id)) return@forEach
            collection.document(id).set(
                mapOf("line" to line, "createdAt" to historySortKey(line)),
                SetOptions.merge()
            ).addOnSuccessListener {
                historyCloudPendingIds.remove(id)
                historyCloudSyncedIds.add(id)
            }.addOnFailureListener {
                historyCloudPendingIds.remove(id)
                Log.e("ECHOS_SYNC", "Envoi historique", it)
                setSyncStatus("Échec sauvegarde historique : ${it.localizedMessage ?: "vérifie les règles Firestore"}")
            }
        }
    }

    private fun syncPreferencesToCloud() {
        val user = firebaseAuth?.currentUser ?: return
        val db = firestore ?: return
        val payload = mapOf(
            "sensitivity" to sensitivity.toDouble(),
            "baseline" to baseline.toDouble(),
            "noiseFloor" to noiseFloor.toDouble(),
            "calibrated" to calibrated,
            "dynamicVoicesEnabled" to dynamicVoicesEnabled,
            "neuralVoiceSelected" to getSharedPreferences("echos_preferences", MODE_PRIVATE).getString("neural_voice_selected", "supertonic_fr_0"),
            "activeCategories" to activeCategories.toList(),
            "dictionaryMode" to dictionaryMode,
            "updatedAt" to getSharedPreferences("echos_preferences", MODE_PRIVATE).getLong("preferences_updated_at", System.currentTimeMillis())
        )
        db.collection("users").document(user.uid).collection("echos").document("settings")
            .set(payload, SetOptions.merge())
            .addOnSuccessListener { setSyncStatus("Données et réglages sauvegardés") }
            .addOnFailureListener {
                Log.e("ECHOS_SYNC", "Envoi des réglages", it)
                setSyncStatus("Échec sauvegarde réglages : ${it.localizedMessage ?: "vérifie les règles Firestore"}")
            }
    }

    private fun setSyncStatus(message: String) {
        syncStatusMessage = message
        runOnUiThread {
            val user = firebaseAuth?.currentUser
            if (::accountStatusView.isInitialized && user != null) {
                accountStatusView.text = "Connecté : ${user.displayName ?: user.email ?: "Compte Google"}\n$message"
            }
        }
    }

    private fun saveCustomDictionary() {
        val arr = JSONArray()
        customEntries.forEach {
            arr.put(JSONObject().put("category", it.category).put("text", it.text.lowercase(Locale.ROOT)))
        }
        getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
            .putString("custom_entries", arr.toString())
            .putString("custom_categories", customCategories.joinToString("\n"))
            .apply()
        if (!applyingRemoteSync) syncCustomDictionaryToCloud()
    }

    private fun savePreferences() {
        if (engineMode == "GHOSTTUBE") sensitivity = GHOSTTUBE_FIXED_COEFFICIENT
        val updatedAt = System.currentTimeMillis()
        getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
            .putFloat("sensitivity", sensitivity)
            .putString("dictionary_mode", dictionaryMode)
            .putFloat("baseline", baseline)
            .putFloat("noise_floor", noiseFloor)
            .putBoolean("calibrated", calibrated)
            .putBoolean("dynamic_voices_enabled", dynamicVoicesEnabled)
            .putString("active_categories", activeCategories.joinToString("\n"))
            .putLong("preferences_updated_at", updatedAt)
            .apply()
        if (!applyingRemoteSync) syncPreferencesToCloud()
    }

    private fun addHistory(message: String) {
        val stamp = SimpleDateFormat("dd/MM/yyyy, HH:mm:ss", Locale.FRANCE).format(Date())
        history.add(0, "$stamp · $message")
        persistHistory()
        refreshHistory()
    }

    private fun persistHistory() {
        getSharedPreferences("echos_preferences", MODE_PRIVATE).edit()
            .putString("history", history.joinToString("\n")).apply()
        if (!applyingRemoteSync) syncHistoryToCloud()
    }

    private fun refreshHistory() {
        if (::historyContainer.isInitialized) {
            historyContainer.removeAllViews()
            if (history.isEmpty()) {
                val emptyCard = card()
                emptyCard.addView(text("Aucun mot détecté.", 15, muted))
                historyContainer.addView(emptyCard)
            } else {
                // Keep the full history on disk/cloud, but render only the latest
                // 100 rows so opening or refreshing this screen stays responsive.
                val grouped = history.take(100).groupBy { it.substringBefore(",") }
                grouped.forEach { (date, entries) ->
                    val dateHeader = text("▰  $date", 12, accent, true).apply {
                        setPadding(dp(3), dp(12), 0, dp(7))
                    }
                    historyContainer.addView(dateHeader)
                    entries.forEach { entry ->
                        val stamp = entry.substringBefore(" · ")
                        val details = entry.substringAfter(" · ", entry)
                        val isWord = details.startsWith("Mot : ")
                        val word = if (isWord) details.substringAfter("Mot : ").substringBefore(" · ") else details
                        val metadata = if (isWord) details.substringAfter(" · ", "") else ""
                        val item = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(14), dp(11), dp(14), dp(11))
                            background = rounded(Color.rgb(13, 29, 51), 13)
                        }
                        if (isWord) {
                            item.addView(text(word, 21, white, true).apply {
                                maxLines = 3
                                setLineSpacing(dp(1).toFloat(), 1f)
                            })
                            if (metadata.isNotBlank()) {
                                item.addView(text(metadata, 10, muted))
                            }
                        } else {
                            item.addView(text(details, 14, white, true))
                        }
                        item.addView(text(stamp.substringAfter(", ", stamp), 10, muted))
                        val params = LinearLayout.LayoutParams(-1, -2).apply {
                            bottomMargin = dp(7)
                        }
                        historyContainer.addView(item, params)
                    }
                }
            }
        }
        if (::recentWordsView.isInitialized) {
            recentWordsView.text = if (history.isEmpty()) "Aucun mot détecté pour le moment."
            else history.take(5).joinToString("\n") { "• " + it.substringAfter("Mot : ").substringBefore(" · ") }
        }
    }

    override fun onDestroy() {
        neuralSpeechThread?.interrupt()
        downloadThread?.interrupt()
        neuralVoiceEngine?.stop()
        neuralVoiceEngine?.release()
        neuralVoiceEngine = null
        piperVoiceEngine?.stop()
        piperVoiceEngine?.release()
        piperVoiceEngine = null
        speechEngine?.stop()
        speechEngine?.shutdown()
        speechEngine = null
        speechReady = false
        super.onDestroy()
    }

    private fun vibrate() {
        try {
            val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            if (v.hasVibrator()) {
                if (android.os.Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(100, VibrationEffect.DEFAULT_AMPLITUDE))
                else {
                    @Suppress("DEPRECATION")
                    v.vibrate(100)
                }
            }
        } catch (_: Exception) {}
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = rounded(panel, 16)
        elevation = dp(2).toFloat()
    }
    private fun text(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(3), 0, dp(5))
    }
    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 11f; isAllCaps = false; setTextColor(white)
        background = rounded(Color.rgb(29, 65, 72), 11)
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(7) }
    }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun space(height: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(height)) }
    private fun match() = LinearLayout.LayoutParams(-1, -2)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}