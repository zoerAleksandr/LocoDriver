package com.z_company.domain.entities.setting

/** Добавляет плечо в конец или заменяет плечо по позиции редактора. */
fun List<ServicePhase>.appendOrReplaceServicePhase(
    phase: ServicePhase,
    index: Int = -1,
): List<ServicePhase> =
    if (index == -1) {
        this + phase
    } else {
        toMutableList().also { it[index] = phase }
    }

/** Добавляет плечо или заменяет существующее с тем же id, не создавая дубль. */
fun List<ServicePhase>.upsertServicePhase(phase: ServicePhase): List<ServicePhase> =
    if (any { it.id == phase.id }) {
        map { if (it.id == phase.id) phase else it }
    } else {
        this + phase
    }

/** Удаляет плечо по id; остальные плечи и их порядок сохраняются. */
fun List<ServicePhase>.removeServicePhase(id: String): List<ServicePhase> =
    filterNot { it.id == id }
