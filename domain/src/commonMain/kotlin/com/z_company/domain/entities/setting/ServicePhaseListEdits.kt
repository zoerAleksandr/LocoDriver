package com.z_company.domain.entities.setting

/** Сохраняет последнее состояние каждого плеча на позиции его первого появления. */
fun List<ServicePhase>.uniqueServicePhasesById(): List<ServicePhase> =
    associateBy { it.id }.values.toList()

/** Добавляет новое плечо в конец или обновляет существующее по id. */
fun List<ServicePhase>.upsertServicePhase(phase: ServicePhase): List<ServicePhase> =
    (this + phase).uniqueServicePhasesById()

/** Удаляет плечо по id; остальные плечи и их порядок сохраняются. */
fun List<ServicePhase>.removeServicePhase(id: String): List<ServicePhase> =
    filterNot { it.id == id }
