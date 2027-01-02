package shop.tbot.app

import org.junit.Assert.*
import org.junit.Test
import shop.tbot.app.core.sameBuilding
import shop.tbot.app.core.withoutLevel

class BuildingTest {
    @Test fun levelsAreTakenOff() {
        assertEquals("Barracks 1", withoutLevel("Barracks 1 Nuclear Level 2"))
        assertEquals("Oil Refinery -1", withoutLevel("Oil Refinery -1 Lv.23"))
        assertEquals("Nuclear Fuel Factory", withoutLevel("Nuclear Fuel Factory Lv.6"))
        assertEquals("Power Plant", withoutLevel("Power Plant Lvl 32"))
        for (stock in listOf("171.00M/245.0M", "860/210", "Queue Full")) assertEquals(stock, withoutLevel(stock))
    }

    @Test fun numbersTellBuildingsApart() {
        assertTrue(sameBuilding("Barracks 1", "Barracks 1")); assertTrue(sameBuilding("Barracks 1", "Barracks l"))
        assertFalse(sameBuilding("Barracks 1", "Barracks 2")); assertFalse(sameBuilding("Barracks 1", "Barracks"))
        assertTrue(sameBuilding("Oil Refinery -2", "Oil Refinery-2")); assertFalse(sameBuilding("Oil Refinery -2", "Oil Refinery -1"))
        assertTrue(sameBuilding("Lab", "Lab 1")) // a requirement without a number means any of them
        assertTrue(sameBuilding("Hospital", "Hospital")); assertFalse(sameBuilding("Hospital", "Smelter"))
        assertTrue(sameBuilding("Water Purifier -1", "Water Purifier -1"))
    }
}
