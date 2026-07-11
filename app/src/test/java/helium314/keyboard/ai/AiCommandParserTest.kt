package helium314.keyboard.ai

import kotlin.test.*

class AiCommandParserTest {
    @Test fun grammarTriggerExtractsCurrentSentence() {
        val match = assertNotNull(AiCommandParser.find("Earlier sentence. this are wrong@@"))
        assertEquals("this are wrong", match.sourceText)
        assertEquals("@@", match.command.trigger)
    }
    @Test fun longestTriggerWins() {
        val commands = listOf(PromptCommand("a", "@", "a"), PromptCommand("b", "@@", "b"))
        assertEquals("b", AiCommandParser.find("text@@", commands)?.command?.name)
    }
    @Test fun emptySourceDoesNotInvoke() { assertNull(AiCommandParser.find("@@")) }
    @Test fun noTriggerDoesNotInvoke() { assertNull(AiCommandParser.find("text")) }
}
