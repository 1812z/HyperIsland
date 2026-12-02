package io.github.hyperisland.compose.component

import androidx.compose.ui.graphics.vector.ImageVector
import java.util.concurrent.ConcurrentHashMap
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector

private val symbolVectors = ConcurrentHashMap<VariableSymbol, ImageVector>()

// Reuse the static vector for components that accept ImageVector across recompositions.
internal val VariableSymbol.imageVector: ImageVector
    get() = symbolVectors.computeIfAbsent(this) { it.toImageVector() }
