package io.github.hyperisland.pet

import io.github.hyperisland.pet.IslandPetRoam.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class IslandPetRoamTest {
    private val rightShelter = IslandPetRoam.Shelter(onRight = true, hidden = 1.6f, peek = 1.2f)
    private val leftShelter = IslandPetRoam.Shelter(onRight = false, hidden = -0.6f, peek = -0.2f)

    @Test
    fun regularMotionsStayOnTheLaneAndMissingCutoutDisablesHiding() {
        val roam = IslandPetRoam(Random(18))
        for (time in 0L..60_000L step 32L) {
            roam.advance(time, 55f, null)
            assertTrue(roam.position in 0f..1f)
            assertFalse(roam.sheltering)
        }
        roam.react(60_001, tappedLeft = true)
        assertEquals(Action.Greet, roam.action)
        roam.react(60_300, tappedLeft = true)
        assertEquals(Action.Hop, roam.action)
        roam.advance(60_800, 55f, null)
        assertTrue(roam.position in 0f..1f)
    }

    @Test
    fun hidingPeeksBetweenTwoAndFourTimesBeforeReturning() {
        for (seed in 0..9) {
            val roam = IslandPetRoam(Random(seed))
            var previous = Action.Pause
            var peeks = 0
            var returned = false
            for (time in 0L..35_000L step 32L) {
                roam.advance(time, 55f, rightShelter)
                if (roam.action == Action.Hidden) assertFalse(roam.visible)
                if (roam.action == Action.PeekHold && previous != Action.PeekHold) peeks++
                if (!roam.sheltering) assertTrue(roam.position in 0f..1f)
                if (previous == Action.HideExit && !roam.sheltering) {
                    returned = true
                    break
                }
                previous = roam.action
            }
            assertTrue(returned)
            assertTrue(peeks in 2..4)
        }
    }

    @Test
    fun tappingTheFirstPeekJumpsOutWithoutAnotherPeek() {
        val roam = IslandPetRoam(Random(11))
        val tapTime = (0L..25_000L step 32L).first { time ->
            roam.advance(time, 55f, leftShelter)
            roam.action == Action.PeekHold
        }
        val peekPosition = roam.position
        roam.react(tapTime, tappedLeft = true)
        assertEquals(Action.HideExit, roam.action)
        assertEquals(peekPosition, roam.position, 0.001f)
        roam.advance(tapTime + 350, 55f, leftShelter)
        assertTrue(roam.lifting > 0f)
        roam.advance(tapTime + 700, 55f, leftShelter)
        assertFalse(roam.sheltering)
        assertTrue(roam.position in 0f..1f)
    }

    @Test
    fun peeksCanUseEitherSideAndThePetStaysOnTheSideItJumpedOutTo() {
        val otherSide = IslandPetRoam.Shelter(false, 1.9f, 2.3f, 2.5f, 3.4f)
        val sides = mutableSetOf<Boolean?>()
        for (seed in 0..9) {
            val roam = IslandPetRoam(Random(seed))
            var returnAt = Long.MAX_VALUE
            for (time in 0L..48_000L step 32L) {
                roam.advance(time, 55f, rightShelter, otherSide)
                if (roam.action == Action.PeekHold && roam.elapsed == 0L) {
                    sides += roam.cameraOnRight
                    assertTrue(roam.remaining in 950L..1_649L)
                }
                if (roam.action == Action.HideExit) returnAt = time + 1_200L
                if (returnAt != Long.MAX_VALUE && !roam.sheltering) {
                    val lane = if (roam.cameraOnRight == true) 0f..1f else 2.5f..3.4f
                    assertTrue(roam.position in lane)
                    if (time >= returnAt) break
                }
            }
            assertTrue(returnAt != Long.MAX_VALUE)
        }
        assertEquals(setOf(true, false), sides)
    }
}
