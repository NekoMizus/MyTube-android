package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RankingTest {
    private val state = Signals(listOf("1"), setOf("1"), setOf("a"), emptySet(), emptyMap())
    private fun item(id: String, owner: String, short: Boolean = false) =
        Candidate(Video(id,"Demo",Channel(owner,owner),true,short=short),JSONObject())
    private val rows = listOf(item("1","a"),item("2","a"),item("3","b"))

    @Test fun weightsApplyToOtherVideosAndDiversityPromotesDifferentCreators() {
        val weights = JSONObject("""{"history":10,"channel":4,"subscribed":1}""")
        assertEquals(listOf("2","1","3"),rank(rows,weights,state).map { it.id })
        weights.put("diversity",1).put("creator_penalty",3)
        assertEquals(listOf("2","3","1"),rank(rows,weights,state).map { it.id })
    }

    @Test fun blocksDoNotDuplicateCardsAndDisabledShortsStayOutOfHome() {
        val items = rows + listOf(item("4","b",true),item("5","b",true))
        val blocks = JSONObject("""{"block_subscriptions":{"label":"Subscriptions","mode":"home"}}""")
        val feed = sections(items,blocks,state)
        assertEquals(listOf("1","2"),feed.blocks.single().items.map { it.id })
        assertEquals(listOf("3"),feed.regular.map { it.id })
        blocks.put("block_shorts",JSONObject("""{"label":"Shorts","mode":"home"}"""))
        assertEquals(2,sections(items,blocks,state).blocks.size)
    }
}
