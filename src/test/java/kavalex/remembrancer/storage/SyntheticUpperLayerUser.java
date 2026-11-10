package kavalex.remembrancer.storage;

import kavalex.remembrancer.ui.ChatView;

/**
 * Канарейка P53: намеренное нарушение матрицы слоёв — класс слоя {@code storage}
 * зависит от {@code ui}.
 *
 * <p>Существует только для того, чтобы {@code ArchitectureTest} доказал: правило
 * {@code layersFollowDependencyMatrix} действительно ловит нарушения, а не проходит
 * слепо. В основные правила класс не попадает — {@code DO_NOT_INCLUDE_TESTS}
 * исключает тестовые классы из импорта.
 */
@SuppressWarnings("unused")
public final class SyntheticUpperLayerUser {

    private ChatView violatesMatrix;
}
