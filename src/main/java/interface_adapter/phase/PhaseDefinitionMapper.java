package interface_adapter.phase;

import entity.graph.GraphDefinition;

import java.util.List;
import java.util.function.Predicate;

/** Portable phase equation and viewport, using the existing graph archive format. */
public final class PhaseDefinitionMapper {
    private PhaseDefinitionMapper() {
    }

    public static String equation(String title) {
        return title == null ? "" : title.replace("\\qquad", " ").replace("\\quad", " ");
    }

    public static boolean isPhase(GraphDefinition definition, Predicate<String> checker) {
        // Native GraphCard definitions carry a camera; phase portraits are flat,
        // single-equation definitions, including a system written on two lines.
        return definition != null && definition.camera() == null && definition.z() == null
                && definition.functions().size() == 1 && checker.test(equation(definition.functions().get(0)));
    }

    public static GraphDefinition from(PhaseState state) {
        if (!state.hasPortrait() || state.getError() != null) {
            throw new IllegalArgumentException("No phase portrait to preserve");
        }
        return new GraphDefinition(List.of(equation(state.getLatex())),
                new GraphDefinition.Range(state.getXMin(), state.getXMax()),
                new GraphDefinition.Range(state.getYMin(), state.getYMax()), null);
    }
}
