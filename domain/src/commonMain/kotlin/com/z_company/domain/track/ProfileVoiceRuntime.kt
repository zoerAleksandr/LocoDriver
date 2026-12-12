package com.z_company.domain.track

/**
 * Adapts the shared Android announcement rules to a native profile screen.
 * Inputs are a confirmed live fix and data on that same base axis, never the chart cursor.
 */
class ProfileVoiceRuntime {
    private val passes = WarningPassTracker()
    private val queue = WarningSpeechQueue()
    private var repeatGuard = WarningRepeatGuard()
    private val repeats = mutableMapOf<String, Pair<VoiceCategorySettings, VoiceRepeatState>>()
    private val interrupted = mutableListOf<WarningSpeech>()
    private var playing: WarningSpeech? = null
    private var movingSince: Long? = null
    private var mayStart = false
    private var previousHead: Double? = null
    private val speedAnnouncement = PermanentSpeedAnnouncement()
    private val stationSpeed = StationSpeedAnnouncement()
    private val wholeSection = WholeSectionSpeedAnnouncementGate()
    private val spokenStations = mutableSetOf<Double>()
    private val brakes = BrakeTestAnnouncements()
    private var brakeKey: String? = null
    private var brakeOrigin: Double? = null
    private var currentValidKeys = emptySet<String>()
    private var currentEnteredWarningKeys = emptySet<String>()
    private var currentGeneration = 0

    fun settings(enabled: Boolean, leadMeters: Int, repeatSeconds: Int, repeatSteps: List<Int>): VoiceCategorySettings =
        VoiceCategorySettings(enabled, leadMeters, when {
            repeatSeconds > 0 -> VoiceRepeat.Time(repeatSeconds)
            repeatSteps.isNotEmpty() -> VoiceRepeat.Distance(repeatSteps)
            else -> VoiceRepeat.Once
        })

    fun warning(key: String, section: String, fromKm: Double, toKm: Double, kind: String, speed: Int, note: String): ResolvedWarning? {
        val type = when (kind) {
            "speed" -> WarningType.SPEED
            "pantograph" -> WarningType.PANTOGRAPH
            "powerOff" -> WarningType.POWER_OFF
            "other" -> WarningType.OTHER
            else -> return null
        }
        if (!fromKm.isFinite() || !toKm.isFinite() || fromKm < 0 || fromKm >= toKm ||
            (type == WarningType.SPEED && speed !in 1..250)) return null
        return ResolvedWarning(
            TrackWarning(key, section, null, null, fromKm, toKm, type, speed.takeIf { it > 0 }, note, ""),
            fromKm, toKm,
        )
    }

    private fun due(key: String, setting: VoiceCategorySettings, now: Long, meters: Double): Boolean {
        val stored = repeats[key]
        val state = if (stored?.first == setting) stored.second else VoiceRepeatState(setting).also {
            repeats[key] = setting to it
        }
        return state.shouldSpeak(now, meters)
    }

    private fun offer(phrase: WarnPhrase, priority: WarningSpeechPriority, key: String? = null, valid: (() -> Boolean)? = null) =
        queue.add(WarningSpeech(phrase, priority, key, valid))

    fun fixTimeoutMs(): Long = VoiceTriggers.FIX_TIMEOUT_MS
    fun finishAcrossGap(speedKmh: Double): Boolean = VoiceTriggers.keepsSpeakingAcrossFixGap(speedKmh)

    /**
     * No upcoming announcements start on an old fix. At Android's high-speed threshold an already
     * playing sentence may finish; otherwise the native player should stop and let it be retried.
     */
    fun suspendFix(allowFinish: Boolean) {
        mayStart = false
        movingSince = null
        previousHead = null
        if (!allowFinish) {
            interrupted += queue.retainCompletion(playing)
            playing?.takeIf { it.priority < WarningSpeechPriority.EXIT }?.let(interrupted::add)
            playing = null
        }
    }

    fun reset() {
        currentGeneration++
        mayStart = false
        previousHead = null
        movingSince = null
        currentValidKeys = emptySet()
        currentEnteredWarningKeys = emptySet()
        repeats.clear()
        queue.clear()
        passes.reset()
        repeatGuard = WarningRepeatGuard()
        interrupted.clear()
        playing = null
        speedAnnouncement.update(null, null, false, false, reset = true)
        stationSpeed.update(null, false, reset = true)
        wholeSection.reset()
        spokenStations.clear()
        brakes.reset(0)
        brakeOrigin = null
        brakeKey = null
    }

    private fun id(speech: WarningSpeech) = speech.key ?: speech.phrase.text

    fun poll(nowMs: Long): WarnPhrase? {
        if (!mayStart || playing != null) return null
        while (true) {
            val speech = queue.poll() ?: return null
            if (speech.shouldPlay?.invoke() == false || !repeatGuard.allows(id(speech), nowMs)) continue
            repeatGuard.started(id(speech), nowMs)
            playing = speech
            return speech.phrase
        }
    }

    fun playbackFinished(performed: Boolean) {
        val item = playing ?: return
        playing = null
        if (performed) {
            repeatGuard.finished(id(item))
            item.onPlayed?.invoke()
        }
    }

    fun fix(
        section: String, axisKm: Double, sectionLength: Double, direction: Int,
        speedKmh: Double, receivedMs: Long, nowMs: Long, trainLengthMeters: Int,
        du61: VoiceCategorySettings, crossings: VoiceCategorySettings, brake: VoiceCategorySettings,
        permanent: VoiceCategorySettings, warningZones: List<ResolvedWarning>, crossingPositions: List<Double>,
        speedRanges: List<PermanentSpeedRange>, track: String, category: PermanentSpeedCategory,
        stations: List<SectionStation>, marks: List<KmMark>, brakeTests: List<SectionBrakeTest>,
        recordedStations: List<BrakeTestAnnouncements.StationTimes>, workStartedMs: Long, wallClockMs: Long,
        latitude: Double, longitude: Double, accuracyM: Float,
    ): Boolean {
        val directionValid = direction == 1 || direction == -1
        if (!directionValid || !axisKm.isFinite() || axisKm !in 0.0..sectionLength ||
            receivedMs > nowMs || !VoiceTriggers.fixIsFresh(receivedMs, nowMs)) {
            suspendFix(false)
            return false
        }
        val moving = VoiceTriggers.isMoving(true, speedKmh, receivedMs, nowMs)
        if (!moving) suspendFix(false) else {
            mayStart = true
            movingSince = movingSince ?: receivedMs
        }
        val lengthKm = trainLengthMeters.takeIf { it > 0 }?.div(1000.0)
        val generation = currentGeneration
        val validKeys = mutableSetOf<String>()
        val active = if (du61.enabled) warningZones.associateBy { "du61|${it.warning.id}" } else emptyMap()
        currentEnteredWarningKeys = active.filterValues { TrackWarnings.headInsideZone(it, axisKm) }.keys
        val mayReplay = moving && VoiceTriggers.readyToReplay(movingSince, nowMs)
        if (mayReplay) {
            interrupted.toList().forEach { old ->
                val key = old.key
                when {
                    old.priority == WarningSpeechPriority.AHEAD && key != null -> repeats[key]?.second?.reset()
                    old.priority == WarningSpeechPriority.ENTER && key?.startsWith("du61|") == true ->
                        active[key]?.let { zone ->
                            offer(zone.warning.spokenEnterPhrase(), old.priority, key) {
                                key in currentEnteredWarningKeys
                            }
                        }
                    else -> queue.add(old)
                }
            }
            interrupted.clear()
        }
        val events = if (du61.enabled && moving) passes.updateAll(warningZones, axisKm, direction, lengthKm) else null
        events?.passages?.forEach { (warning, event) ->
            val key = "du61|${warning.id}"
            when (event) {
                WarningEvent.ENTER -> offer(warning.spokenEnterPhrase(), WarningSpeechPriority.ENTER, key) {
                    key in currentEnteredWarningKeys
                }
                WarningEvent.EXIT -> if (lengthKm != null) warning.spokenExitPhrase()?.let {
                    offer(it, WarningSpeechPriority.EXIT, key)
                }
            }
        }
        if (du61.enabled) active.forEach { (key, zone) ->
            val distance = TrackWarnings.distanceAheadM(zone, axisKm, direction)
            if (distance == null) repeats.remove(key)
            else if (distance <= du61.distanceM * 1.15) {
                validKeys += key
                if (moving && due(key, du61, nowMs, distance))
                    offer(zone.warning.spokenPhrase(TrackWarnings.roundedMeters(distance)), WarningSpeechPriority.AHEAD, key) {
                        generation == currentGeneration && key in currentValidKeys
                    }
            } else repeats[key]?.second?.reset()
        }
        if (events?.noMore == true && lengthKm != null) offer(WarnPhrases.duNoMore(), WarningSpeechPriority.NO_MORE)

        if (crossings.enabled) crossingPositions.distinct().forEach { km ->
            val distance = (km - axisKm) * direction * 1000
            val key = "cross|$km"
            if (distance < -50) repeats.remove(key)
            if (distance in 0.0..(crossings.distanceM * 1.15)) {
                validKeys += key
                if (moving && due(key, crossings, nowMs, distance)) {
                    val meters = if (distance < 150) 0 else TrackWarnings.roundedMeters(distance)
                    offer(WarnPhrases.crossing(meters), WarningSpeechPriority.AHEAD, key) { key in currentValidKeys }
                }
            } else if (distance > crossings.distanceM * 1.15) repeats[key]?.second?.reset()
        }

        if (workStartedMs > 0 && recordedStations.isNotEmpty()) {
            brakes.observeMotion(com.z_company.domain.autorecord.MotionSample(wallClockMs, latitude, longitude, speedKmh, accuracyM))
            brakes.observeStationTimes(recordedStations, wallClockMs, category == PermanentSpeedCategory.PASSENGER, workStartedMs)
            val departure = brakes.departure
            if (departure?.key != brakeKey) {
                brakeKey = departure?.key
                val name = departure?.station?.name?.trim()?.lowercase()?.replace('ё', 'е')
                brakeOrigin = stations.filter { it.name.trim().lowercase().replace('ё', 'е') == name }.singleOrNull()?.km
            }
            val applicable = brakeTests.filter { it.appliesToTrain(category == PermanentSpeedCategory.PASSENGER) }
            val brakeEvents = if (brakeOrigin != null || brakes.progress != null)
                brakes.updatePosition(axisKm, direction, moving, stations, applicable, section, brakeOrigin) else emptyList()
            if (brake.enabled) brakeEvents.forEach { event ->
                when (event) {
                    is BrakeTestAnnouncements.Event.Stretch -> {
                        val location = event.test.locationOn(section)
                        val key = brakeKey
                        VoiceTriggers.brakeStretchPhrase(event.reason, event.test, marks)
                            ?.let { phrase ->
                                queue.add(WarningSpeech(phrase, WarningSpeechPriority.ENTER, "brake-intro|$key",
                                    shouldPlay = { brakeKey == key && brakes.target == event.test },
                                    onPlayed = { brakes.markAnnounced(location) }))
                            }
                    }
                    is BrakeTestAnnouncements.Event.AtPlace -> offer(WarnPhrases.brakeAtPlace(), WarningSpeechPriority.ENTER)
                }
            }
            if (brake.enabled) brakes.approachTargets(axisKm, direction, brakeKey != null, applicable) { false }.forEach { place ->
                val key = "brake|${place.km}"
                validKeys += key
                val distance = VoiceTriggers.brakeTestDistanceM(place, axisKm, direction)
                if (moving && due(key, brake, nowMs, distance))
                    offer(VoiceTriggers.brakeApproachPhrase(TrackWarnings.roundedMeters(distance)), WarningSpeechPriority.AHEAD, key) {
                        key in currentValidKeys
                    }
            }
        }

        if (permanent.enabled && track.isNotBlank() && lengthKm != null) {
            val current = permanentSpeedUnderTrain(speedRanges, track, category, axisKm + direction * 1e-8, direction, lengthKm)
            val changes = permanentSpeedChangesForTrain(speedRanges, track, category, sectionLength, direction, lengthKm)
            val previous = previousHead
            val change = previous?.let { permanentSpeedChangeTakenEffect(it, axisKm, direction, changes) }
            // Increases are never spoken without a successfully resolved temporary-warning context
            // (the native adapter supplies no permanent ranges before that context is ready).
            val restricted = TrackWarnings.trainOnSpeedRestriction(warningZones, axisKm, direction, lengthKm)
            val decision = speedAnnouncement.update(change, current, moving, restricted)
            if (decision is PermanentSpeedAnnouncement.Decision.Speak) {
                val priority = if (!decision.increase) WarningSpeechPriority.ENTER
                else if (decision.afterExit) WarningSpeechPriority.AFTER_EXIT else WarningSpeechPriority.AHEAD
                offer(WarnPhrases.constNewSpeed(decision.speed), priority)
            }
            if (moving) {
                val passed = previous?.let { stationsCrossed(it, axisKm, direction, stations).lastOrNull() }
                val station = stationSpeed.update(passed, restricted)
                if (station is StationSpeedAnnouncement.Decision.Speak) {
                    val priority = if (station.afterExit) WarningSpeechPriority.AFTER_EXIT else WarningSpeechPriority.AHEAD
                    val stationKm = station.station.km
                    // Stretch limits (DU-61) join the permanent-speed intro; without them - the plain speed phrase.
                    val stretchEnd = stations.map { it.km }
                        .filter { it.isFinite() && (it - stationKm) * direction > 1e-9 }
                        .minByOrNull { (it - stationKm) * direction }
                        ?: if (direction > 0) sectionLength else 0.0
                    val limits = TrackWarnings.speedRestrictionsAheadOnStretch(warningZones, axisKm, direction, stretchEnd)
                    if (limits.isNotEmpty()) {
                        if (spokenStations.add(stationKm)) {
                            val future = futureSegmentSpeed(speedRanges, track, category, stations, stationKm, direction, sectionLength)
                            VoiceTriggers.duSummaryPhrase(future?.speed, limits, direction, marks)?.let { offer(it, priority) }
                        }
                    } else {
                        val future = futureSegmentSpeed(speedRanges, track, category, stations, stationKm, direction, sectionLength)
                        if (future != null && if (future.allFutureSegmentsSame) wholeSection.shouldAnnounce(section, direction)
                            else spokenStations.add(stationKm)) {
                            val phrase = if (future.allFutureSegmentsSame) WarnPhrases.constSpeedWholeSection(future.speed)
                                else WarnPhrases.constSpeed(future.speed)
                            offer(phrase, priority)
                        }
                    }
                }
            }
            // Only the nearest change ahead is announced: a change behind a short intermediate zone
            // (80 -> 60 for two hundred meters -> 80) is not named until the head enters that zone.
            val nearest = nearestPermanentSpeedChange(changes, axisKm, direction)
            changes.forEach { changeAhead ->
                val key = "spd|${changeAhead.axisKm}"
                if (changeAhead !== nearest) {
                    repeats.remove(key)
                    return@forEach
                }
                val after = changeAhead.after ?: return@forEach
                val location = if (changeAhead.waitsForTail) changeAhead.axisKm - direction * lengthKm else changeAhead.axisKm
                val meters = (location - axisKm) * direction * 1000
                if (meters <= 0) repeats.remove(key) else if (meters <= permanent.distanceM * 1.15 && current != null) {
                    validKeys += key
                    if (moving && previous != null && (axisKm - previous) * direction > 1e-9 &&
                        due(key, permanent, nowMs, meters))
                        offer(WarnPhrases.constChangeExact(TrackWarnings.roundedMeters(meters), after), WarningSpeechPriority.AHEAD, key) {
                            key in currentValidKeys
                        }
                } else repeats[key]?.second?.reset()
            }
        } else {
            speedAnnouncement.update(null, null, false, false, reset = true)
            stationSpeed.update(null, false, reset = true)
        }
        previousHead = axisKm
        currentValidKeys = validKeys
        return moving
    }
}
