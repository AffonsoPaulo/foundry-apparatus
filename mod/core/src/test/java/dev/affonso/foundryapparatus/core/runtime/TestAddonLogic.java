package dev.affonso.foundryapparatus.core.runtime;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ConditionResult;
import dev.affonso.foundryapparatus.api.v1.CustomActionFactory;
import dev.affonso.foundryapparatus.api.v1.CustomConditionFactory;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.MachineActions;
import dev.affonso.foundryapparatus.api.v1.MachineView;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.integration.BuiltInFoundryExtension;
import dev.affonso.foundryapparatus.core.integration.ExtensionProvider;
import dev.affonso.foundryapparatus.core.integration.ExtensionRegistry;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

/** A test addon ({@code testaddon}) with two conditions and two actions, one of each failing on purpose. */
final class TestAddonLogic implements FoundryExtension {

    static ExtensionRegistry registry() {
        return ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(), ExtensionProvider.of(new TestAddonLogic(), "testaddon")));
    }

    private static double number(JsonObject p, String name) {
        return p.get(name).orElse(null) instanceof JsonValue.JsonNumber n ? n.value().doubleValue() : Double.NaN;
    }

    @Override
    public ApiVersion requiredApiVersion() {
        return FoundryApiV1.API_VERSION;
    }

    @Override
    public void register(ExtensionRegistrar r) {
        r.registerCondition(condition("heat_over", List.of(ParameterDescriptor.required("threshold", ParameterDescriptor.ValueType.NUMBER)),
                (p, m) -> m.variable("heat").isEmpty() ? ConditionResult.UNKNOWN
                        : m.variable("heat").getAsDouble() > number(p, "threshold") ? ConditionResult.TRUE : ConditionResult.FALSE));
        r.registerCondition(condition("explodes", List.of(), (p, m) -> {
            throw new IllegalStateException("condition broke");
        }));
        r.registerAction(action("heat_to", List.of(ParameterDescriptor.required("value", ParameterDescriptor.ValueType.NUMBER)), (p, m) -> {
            boolean done = m.setVariable("heat", number(p, "value"));
            m.emitEvent("heated");
            return done;
        }));
        r.registerAction(action("crash", List.of(), (p, m) -> {
            throw new NoClassDefFoundError("missing/Clazz");
        }));
    }

    private static CustomConditionFactory condition(String name, List<ParameterDescriptor> params,
            BiFunction<JsonObject, MachineView, ConditionResult> body) {
        ConditionDescriptor d = new ConditionDescriptor(Identifier.of("testaddon", name), params);
        return new CustomConditionFactory() {
            @Override
            public ConditionDescriptor descriptor() {
                return d;
            }

            @Override
            public ConditionResult test(JsonObject p, MachineView m) {
                return body.apply(p, m);
            }
        };
    }

    private static CustomActionFactory action(String name, List<ParameterDescriptor> params, BiPredicate<JsonObject, MachineActions> body) {
        ActionDescriptor d = new ActionDescriptor(Identifier.of("testaddon", name), params, false);
        return new CustomActionFactory() {
            @Override
            public ActionDescriptor descriptor() {
                return d;
            }

            @Override
            public boolean execute(JsonObject p, MachineActions m) {
                return body.test(p, m);
            }
        };
    }
}
