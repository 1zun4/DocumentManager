package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.payment.Payment

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public data class Draft(
    val pages: List<Int>,
    val project: List<String>? = null,
    val type: String? = null,
    val correspondent: String? = null,
    val title: String = "",
    val created: LocalDate? = null,
    val payment: Payment? = null,
    val deadline: Deadline? = null,
)

/** @agent claude-opus-5-5 */
public data class Catalog(
    val projects: List<List<String>> = emptyList(),
    val types: List<String> = emptyList(),
    val correspondents: List<String> = emptyList(),
)

/** @agent claude-opus-5-5 */
public data class Proposal(
    val drafts: List<Draft>,
    val failures: List<ServiceException>,
    val repeats: Map<Int, Int> = emptyMap(),
)
