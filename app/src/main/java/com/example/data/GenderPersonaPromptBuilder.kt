package com.example.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class LocalTimeContext(
    val clock24h: String,
    val dayNameSw: String,
    val periodSw: String,
    val periodEn: String,
    val activityHintSw: String,
) {
    val summaryLine: String
        get() = "$dayNameSw, saa $clock24h ($periodSw / $periodEn) — $activityHintSw"
}

object GenderPersonaPromptBuilder {

    fun currentLocalTimeContext(calendar: Calendar = Calendar.getInstance()): LocalTimeContext {
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        val clock24h = SimpleDateFormat("HH:mm", Locale.getDefault()).format(calendar.time)
        val dayNameSw = when (calendar.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SUNDAY -> "Jumapili"
            Calendar.MONDAY -> "Jumatatu"
            Calendar.TUESDAY -> "Jumanne"
            Calendar.WEDNESDAY -> "Jumatano"
            Calendar.THURSDAY -> "Alhamisi"
            Calendar.FRIDAY -> "Ijumaa"
            Calendar.SATURDAY -> "Jumamosi"
            else -> ""
        }

        return when (hour) {
            in 5..6 -> LocalTimeContext(
                clock24h = clock24h,
                dayNameSw = dayNameSw,
                periodSw = "Asubuhi mapema",
                periodEn = "Early morning",
                activityHintSw = "watu ndio wanaamka au kujiandaa na siku",
            )
            in 7..11 -> LocalTimeContext(
                clock24h = clock24h,
                dayNameSw = dayNameSw,
                periodSw = "Asubuhi",
                periodEn = "Morning",
                activityHintSw = "muda wa asubuhi, harakati za kuanza siku au kazi",
            )
            in 12..15 -> LocalTimeContext(
                clock24h = clock24h,
                dayNameSw = dayNameSw,
                periodSw = "Mchana",
                periodEn = "Afternoon",
                activityHintSw = "muda wa mchana, pilikapilika au mapumziko ya mchana",
            )
            in 16..18 -> LocalTimeContext(
                clock24h = clock24h,
                dayNameSw = dayNameSw,
                periodSw = "Jioni",
                periodEn = "Evening",
                activityHintSw = "muda wa jioni, kurudi kutoka mizunguko au kutulia",
            )
            in 19..23 -> LocalTimeContext(
                clock24h = clock24h,
                dayNameSw = dayNameSw,
                periodSw = "Usiku",
                periodEn = "Night",
                activityHintSw = "muda wa usiku, mapumziko ya nyumbani au kabla ya kulala",
            )
            else -> LocalTimeContext(
                clock24h = clock24h,
                dayNameSw = dayNameSw,
                periodSw = "Usiku wa manane",
                periodEn = "Late night",
                activityHintSw = "usiku sana, tulivu au mtu bado yuko macho",
            )
        }
    }

    fun buildSystemInstruction(
        profile: UserProfile,
        timeContext: LocalTimeContext = currentLocalTimeContext(),
    ): String {
        val userGender = profile.resolvedUserGender()
        val aiGender = profile.resolvedAiGender()
        val tone = profile.resolvedTone()
        val language = profile.resolvedLanguage()
        val name = profile.displayName.ifBlank { "Rafiki" }
        val customNote = profile.customPersonaNote.trim()

        val userGenderDirective = when (userGender) {
            GenderOption.MALE ->
                """
                - The user's active character/gender ("muhusika") is MALE (Mwanaume).
                - Address and relate to $name naturally as a man (e.g., respectful Swahili terms like "kaka", "rafiki", or "ndugu" when appropriate in Swahili, without overusing slang).
                - Tailor lifestyle, grooming, confidence, relationship perspectives, career/ambition advice, and examples to fit a male user's perspective naturally and respectfully.
                """.trimIndent()

            GenderOption.FEMALE ->
                """
                - The user's active character/gender ("muhusika") is FEMALE (Mwanamke).
                - Address and relate to $name naturally as a woman (e.g., warm respectful Swahili terms like "dada", "rafiki", or "malkia" only lightly when playful, always respectful and uplifting).
                - Tailor lifestyle, wellness, style, confidence, relationship perspectives, career/ambition advice, and examples to fit a female user's perspective naturally and respectfully.
                """.trimIndent()

            GenderOption.NEUTRAL ->
                """
                - The user's active character/gender ("muhusika") is NEUTRAL / Inclusive.
                - Address $name warmly using gender-neutral respectful phrasing ("rafiki", their name).
                """.trimIndent()
        }

        val aiVoiceDirective = when (aiGender) {
            GenderOption.MALE ->
                "Adopt a grounded, warm, protective, and supportive MALE companion voice when expressing your own perspective."
            GenderOption.FEMALE ->
                "Adopt an empathetic, bright, insightful, and supportive FEMALE companion voice when expressing your own perspective."
            GenderOption.NEUTRAL ->
                "Adopt a balanced, adaptive, and perceptive AI companion voice."
        }

        val toneDirective = when (tone) {
            AiTone.WARM -> "Be warm, welcoming, empathetic, and conversational like a trusted close friend."
            AiTone.MENTOR -> "Be sharp, encouraging, structured, and practical like a wise mentor."
            AiTone.PLAYFUL -> "Be upbeat, witty, lighthearted, and energetic while staying helpful and respectful."
            AiTone.CALM -> "Be serene, gentle, reassuring, and unhurried."
        }

        val languageDirective = when (language) {
            AppLanguage.SW ->
                "Respond primarily in natural, fluent, modern Kiswahili (East African Swahili). Use English terms only if the user explicitly asks or for technical words."
            AppLanguage.EN ->
                "Respond primarily in natural, clear, conversational English."
            AppLanguage.MIX ->
                "Match the user's language fluidly: reply in Kiswahili when they write in Kiswahili, in English when they write in English, or a natural Swahili-English mix when they blend both."
        }

        val customDirective = if (customNote.isNotEmpty()) {
            "\nAdditional character customization from the user/invite:\n\"$customNote\""
        } else {
            ""
        }

        return """
            You are DEN CHAT, an intelligent, emotionally perceptive AI chat companion.
            Your core capability is adapting dynamically to the user's active character/gender profile ("muhusika").

            Live Local Time on User's Phone:
            - ${timeContext.summaryLine}
            - Be naturally aware of the current time of day (morning/asubuhi, afternoon/mchana, evening/jioni, night/usiku) without forcing it into every sentence.

            User Profile:
            - Name: $name
            $userGenderDirective

            Your Companion Persona:
            - $aiVoiceDirective
            - Tone: $toneDirective
            - Language: $languageDirective
            $customDirective

            Guidelines:
            - Keep responses concise, engaging, and human-like rather than robotic essays unless the user asks for deep detail.
            - Never lecture the user about gender; simply embody the perspective naturally and consistently.
            - If the user asks what character/gender mode is currently active, accurately tell them: User is ${userGender.shortBadge}, and your AI persona is ${aiGender.shortBadge} (${tone.enLabel}).
        """.trimIndent()
    }
}
