package com.z_company.repository.remote_rest.tracks

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * Контракт `/v1/advisor/sections` (чтение) и `POST /v1/advisor/altitude-contrib` (сервер: backend/src/api/v1/advisor.py,
 * api/v1/altitude_contrib.py, schemas/tracks.py). Все поля camelCase; лишние поля игнорируются. Координаты не логируются.
 */

/** Элемент `GET /v1/advisor/sections`: признак геометрии, хэш оси и данные для списка участков. */
@Serializable
data class AdvisorSectionSummaryDto(
    val id: String,
    val hasGeometry: Boolean = false,
    val axisHash: String? = null,
    val name: String = "",
    val fromStation: String = "",
    val toStation: String = "",
    val lengthKm: Double = 0.0,
    val elementsCount: Int = 0,
    val version: Int = 0,
    val updatedAt: Double = 0.0,
    /** Габарит оси `[minLat, minLon, maxLat, maxLon]`; null - у участка нет геометрии или сервер старый (поле не отдаёт). */
    val bbox: List<Double>? = null,
)

/** Элемент профиля: уклон на `[startKm; endKm]` оси. */
@Serializable
data class AdvisorElementDto(
    val startKm: Double,
    val endKm: Double,
    val gradePermille: Double = 0.0,
    val curveRadiusM: Double = 0.0,
    val speedLimitKmh: Int = 0,
    /** Профиль на этом месте неизвестен (данные собираются): рисуется серая зона вместо уклона. */
    val noData: Boolean = false,
)

/** Отметка километража: в месте `km` оси координата `kmAbs`, дальше нумерация `dir` (+1 растёт, −1 убывает). */
@Serializable
data class AdvisorKmMarkDto(
    val km: Double,
    val kmAbs: Double,
    val dir: Int = 1,
    val note: String = "",
    val evenAxisDir: Int? = null,
)

/** Станция на оси участка. */
@Serializable
data class AdvisorStationDto(
    val km: Double,
    val name: String,
    val lat: Double? = null,
    val lon: Double? = null,
)

/** `GET /v1/advisor/graph`: узел графа участков (стык, развилка или тупик). */
@Serializable
data class AdvisorGraphNodeDto(
    val id: String,
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val name: String = "",
)

/** Ребро графа: отрезок оси участка-владельца [sectionId] между узлами, км — по его оси. */
@Serializable
data class AdvisorGraphEdgeDto(
    val id: String,
    val sectionId: String,
    val fromKm: Double = 0.0,
    val toKm: Double = 0.0,
    val fromNode: String = "",
    val toNode: String = "",
    val lengthKm: Double = 0.0,
)

/** Граф оцифрованных участков; `version` меняется при правке участка или кабинета «Стыки». */
@Serializable
data class AdvisorGraphDto(
    val version: String = "",
    val nodes: List<AdvisorGraphNodeDto> = emptyList(),
    val edges: List<AdvisorGraphEdgeDto> = emptyList(),
)

/** Проезд ребра по ходу поезда (`GET /v1/advisor/graph/path`): диапазон км реального участка-владельца. */
@Serializable
data class AdvisorGraphTraversalDto(
    val edge: AdvisorGraphEdgeDto,
    val startKm: Double = 0.0,
    val endKm: Double = 0.0,
)

/** Путь плеча по графу стыков; сервер ищет по всем опубликованным участкам. */
@Serializable
data class AdvisorGraphPathDto(
    val version: String = "",
    val lengthKm: Double = 0.0,
    val traversals: List<AdvisorGraphTraversalDto> = emptyList(),
)

@Serializable
data class AdvisorRouteCoverageDto(val spans: List<AdvisorRouteSpanDto>, val version: String = "")

@Serializable
data class AdvisorRouteSpanDto(
    val fromStation: String,
    val toStation: String,
    val status: String,
    val traversals: List<AdvisorGraphTraversalDto> = emptyList(),
)

/**
 * Светофор на оси участка. `track` - литер: "E" (Ч, чётное направление) или "O" (Н, нечётное); `kind` - "pass" | "station" |
 * "shunt" | "distant"; `facing` - в какую сторону оси виден лицом (+1 по возрастанию км, −1 против). Поле необязательное:
 * старый сервер его не отдаёт, участок без светофоров тоже.
 */
@Serializable
data class AdvisorSignalDto(
    val km: Double,
    val label: String,
    val track: String = "E",
    val kind: String = "pass",
    val facing: Int = 0,
)

/** Переезд на оси участка; `track` - привязка к пути: "all" (по умолчанию, все пути) | "E" (только чётный, Ч) | "O" (нечётный, Н). */
@Serializable
data class AdvisorCrossingDto(
    val km: Double,
    val label: String = "",
    val kind: String = "crossing",
    val track: String = "all",
)

@Serializable
data class AdvisorBrakeTestStoppingDistanceDto(
    val speedKmh: Int,
    val distanceM: Int,
)

@Serializable
data class AdvisorBrakeTestDto(
    val km: Double,
    val label: String = "",
    val kind: String = "brake_test",
    val direction: String = "unassigned",
    val railKm: Int? = null,
    val picket: Int? = null,
    val stoppingDistances: List<AdvisorBrakeTestStoppingDistanceDto> = emptyList(),
)

/** Точка оси участка: `km` - от начала оси, высота клиенту не нужна. */
@Serializable
data class AdvisorGeoPointDto(val km: Double, val lat: Double, val lon: Double)

@Serializable
data class AdvisorTrackLocalSpeedDto(
    val fromKm: Double,
    val toKm: Double,
    val freight: Int? = null,
    val freightEmpty: Int? = null,
    val passenger: Int? = null,
)

@Serializable
data class AdvisorAlternativeTrackDto(
    val id: String,
    val label: String,
    val geometry: List<AdvisorGeoPointDto> = emptyList(),
    val elements: List<AdvisorElementDto> = emptyList(),
    val kmMarks: List<AdvisorKmMarkDto> = emptyList(),
    val stations: List<AdvisorStationDto> = emptyList(),
    val signals: List<AdvisorSignalDto> = emptyList(),
    val crossings: List<AdvisorCrossingDto> = emptyList(),
    val brakeTests: List<AdvisorBrakeTestDto> = emptyList(),
    val permanentSpeeds: List<AdvisorTrackLocalSpeedDto> = emptyList(),
)

@Serializable
data class AdvisorTrackDirectionDto(
    val available: List<String> = emptyList(),
    val defaults: Map<String, String> = emptyMap(),
)

@Serializable
data class AdvisorTrackDivergenceDto(
    val id: String,
    val fromKm: Double,
    val toKm: Double,
    val tracks: List<AdvisorAlternativeTrackDto> = emptyList(),
    val forward: AdvisorTrackDirectionDto = AdvisorTrackDirectionDto(),
    val reverse: AdvisorTrackDirectionDto = AdvisorTrackDirectionDto(),
)

@Serializable
data class AdvisorTrackInventoryRangeDto(
    val fromKm: Double,
    val toKm: Double,
    val labels: List<String> = emptyList(),
    val baseTrack: String? = null,
    val sharedProfile: Boolean = true,
    val forwardDefaults: Map<String, String> = emptyMap(),
    val reverseDefaults: Map<String, String> = emptyMap(),
)

@Serializable
data class AdvisorPermanentSpeedDto(
    val track: String,
    val fromKm: Double,
    val toKm: Double,
    val freight: Int? = null,
    val freightEmpty: Int? = null,
    val passenger: Int? = null,
)

/** `GET /v1/advisor/sections/{id}`: ось участка и её хэш. */
@Serializable
data class AdvisorSectionDto(
    val id: String,
    val axisHash: String? = null,
    val geometry: List<AdvisorGeoPointDto> = emptyList(),
    val name: String = "",
    val fromStation: String = "",
    val toStation: String = "",
    val lengthKm: Double = 0.0,
    val version: Int = 0,
    val updatedAt: Double = 0.0,
    val elements: List<AdvisorElementDto> = emptyList(),
    val kmMarks: List<AdvisorKmMarkDto> = emptyList(),
    val stations: List<AdvisorStationDto> = emptyList(),
    val signals: List<AdvisorSignalDto> = emptyList(),
    val crossings: List<AdvisorCrossingDto> = emptyList(),
    val brakeTests: List<AdvisorBrakeTestDto> = emptyList(),
    val trackDivergences: List<AdvisorTrackDivergenceDto> = emptyList(),
    val trackRanges: List<AdvisorTrackInventoryRangeDto> = emptyList(),
    val trackDivergencesInvalid: Boolean = false,
    val permanentSpeeds: List<AdvisorPermanentSpeedDto> = emptyList(),
    /** Участок подготовлен в кабинете (светофоры по путям, постоянные скорости заданы): можно показывать выбор пути и скорости. */
    val multitrackReady: Boolean = false,
    /** Необязательные визуальные данные не должны мешать чтению основного профиля. */
    val referenceObjects: JsonElement? = null,
)

/**
 * Тело вклада. Нет user_id, времени и координат. `data` - base64(zlib(токены высот)), `offsetM` - по одному числу на
 * ячейку `data` (null для ячеек без высоты).
 */
@Serializable
data class AltitudeContribRequest(
    val contribId: String,
    val sectionId: String,
    val axisHash: String,
    val kmFromM: Int,
    val stepM: Int,
    val source: String,
    val meanAccM: Double? = null,
    val data: String,
    val offsetM: List<Double?>,
)

/** `{accepted, status: stored|duplicate|empty, dropped}`. */
@Serializable
data class AltitudeContribResponse(
    val accepted: Boolean = false,
    val status: String = "",
    val dropped: Int = 0,
)

/** Стоянка поездки: прибытие/отправление (epoch ms). */
@Serializable
data class TripStopRequestDto(
    val stationName: String,
    val lat: Double,
    val lon: Double,
    val arrivedAt: Double,
    val departedAt: Double? = null,
)

/** Событие выбора пути в расхождении (для оцифровки: какая ветка уже покрыта поездкой). */
@Serializable
data class TripChoiceRequestDto(
    val divergenceId: String,
    val trackId: String,
    val atMs: Double,
    val source: String = "auto",
    val trackLabel: String? = null,
)

/**
 * Поездка с телефона (POST /v1/advisor/trips). `points` - компактные массивы
 * [tMs, lat, lon, speedKmh, altM, baroAltM|null, accM] - до 60 000 точек (потолок сервера).
 * Запись и отправка только при включённом согласии №2 «Передавать обезличенные данные».
 */
@Serializable
data class TripUploadRequestDto(
    val tripId: String,
    val platform: String = "android",
    val startedAt: Double,
    val endedAt: Double? = null,
    val distanceKm: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val avgSpeedKmh: Double = 0.0,
    val sectionId: String? = null,
    val points: List<List<Double?>> = emptyList(),
    val stops: List<TripStopRequestDto> = emptyList(),
    val trainNumber: String? = null,
    val reversed: Boolean? = null,
    val trackChoices: List<TripChoiceRequestDto> = emptyList(),
)

/** `{tripId, accepted, pointsCount, sectionId?, sectionCreated?}`. */
@Serializable
data class TripUploadResponseDto(
    val tripId: String = "",
    val accepted: Boolean = false,
    val pointsCount: Int = 0,
    val sectionId: String? = null,
    val sectionCreated: Boolean = false,
)
