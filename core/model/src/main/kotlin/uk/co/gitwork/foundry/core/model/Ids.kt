package uk.co.gitwork.foundry.core.model

import java.util.UUID

/**
 * Identifiers are client-generated UUID strings so that every entity can be created
 * offline and still be globally unique when it reaches Foundry. Never derive an id
 * from content or device serials (privacy, and collisions across devices).
 */
object FoundryIds {
    fun newId(): String = UUID.randomUUID().toString()
}
