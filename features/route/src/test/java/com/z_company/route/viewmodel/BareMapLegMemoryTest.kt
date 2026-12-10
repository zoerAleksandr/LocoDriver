package com.z_company.route.viewmodel

import com.z_company.domain.entities.setting.ServicePhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Запомненное плечо карты без поезда (TrainMapLegViewModel): с ним карта открывается снова. */
class BareMapLegMemoryTest {
    private val legs = listOf(
        ServicePhase(departureStation = "Луга", arrivalStation = "Веймарн", distance = 165),
        ServicePhase(departureStation = "Веймарн", arrivalStation = "Луга", distance = 200),
    )

    @Test fun rememberedLegIsFoundAmongTheLoadedOnes() {
        assertEquals(legs[1], legs.legById(legs[1].id))
    }

    @Test fun nothingIsSelectedWithoutARememberedOne() {
        assertNull(legs.legById(null))
    }

    @Test fun deletedOrForeignLegIsNotSelected() {
        // Плечо удалили или вошли в другой аккаунт: запомненный id ни к чему не приводит — карта просит выбрать плечо.
        assertNull(legs.legById("00000000-0000-0000-0000-000000000000"))
        assertNull(emptyList<ServicePhase>().legById(legs[0].id))
    }
}
