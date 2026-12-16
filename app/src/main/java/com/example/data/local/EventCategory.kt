package com.example.data.local

/**
 * Genre the user can force on a random event from the event sheet.
 *
 * [RANDOM] carries no directive, so generation behaves exactly as it did
 * before the picker existed. The other entries only steer the event
 * generation prompt; they are not persisted with the resolved history entry.
 */
enum class EventCategory(val label: String, val promptDirective: String?) {
    RANDOM("Random", null),
    COMBAT("Combat", "a fight, duel, ambush, chase, or tense standoff with real stakes"),
    ACCIDENT("Accident", "a mishap, injury, crash, or something breaking at the worst moment"),
    SOCIAL_DRAMA("Social Drama", "a feud, betrayal, callout, rumor, or public embarrassment"),
    MYSTERY("Mystery", "a secret uncovered, strange discovery, disappearance, or investigation"),
    DISASTER("Disaster", "a storm, fire, blackout, outbreak, or crisis hitting the whole universe"),
    CRIME("Crime", "a heist, theft, arrest, scandal, or legal trouble")
}
