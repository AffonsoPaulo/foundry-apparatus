package dev.affonso.foundryapparatus.testaddon;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ConditionResult;
import dev.affonso.foundryapparatus.api.v1.CustomActionFactory;
import dev.affonso.foundryapparatus.api.v1.CustomConditionFactory;
import dev.affonso.foundryapparatus.api.v1.MachineActions;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.ExtensionStorage;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.MachineView;
import dev.affonso.foundryapparatus.api.v1.ResourceCodec;
import dev.affonso.foundryapparatus.api.v1.ResourceStorageFactory;
import dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The test addon's extension, found through {@code META-INF/services}: a resource type {@code fa_test_addon:mana} (a plain
 * amount, saved as a number) and a condition {@code fa_test_addon:gate} that holds while the system property
 * {@value #GATE_PROPERTY} is {@code open}, so a test can change it without touching the machine.
 */
public final class TestAddonExtension implements FoundryExtension {

    public static final Identifier MANA = Identifier.of(TestAddonMod.MOD_ID, "mana");
    public static final Identifier GATE = Identifier.of(TestAddonMod.MOD_ID, "gate");
    public static final String GATE_PROPERTY = "fa_test_addon.gate";
    /** Adds 1 to the machine's number variable {@code bumps}. */
    public static final Identifier BUMP = Identifier.of(TestAddonMod.MOD_ID, "bump");
    /** Always throws, to show that only that step is skipped ({@code FA-API-009}). */
    public static final Identifier CRASH = Identifier.of(TestAddonMod.MOD_ID, "crash");

    @Override
    public ApiVersion requiredApiVersion() {
        return FoundryApiV1.API_VERSION;
    }

    @Override
    public void register(ExtensionRegistrar registrar) {
        registrar.registerResourceType(new ManaType());
        ConditionDescriptor gate = new ConditionDescriptor(GATE, List.of());
        registrar.registerCondition(new CustomConditionFactory() {
            @Override
            public ConditionDescriptor descriptor() {
                return gate;
            }

            @Override
            public ConditionResult test(JsonObject params, MachineView machine) {
                return "open".equals(System.getProperty(GATE_PROPERTY)) ? ConditionResult.TRUE : ConditionResult.FALSE;
            }
        });
        registrar.registerAction(new CustomActionFactory() {
            @Override
            public ActionDescriptor descriptor() {
                return new ActionDescriptor(BUMP, List.of(), false);
            }

            @Override
            public boolean execute(JsonObject params, MachineActions machine) {
                return machine.setVariable("bumps", machine.variable("bumps").orElse(0) + 1);
            }
        });
        registrar.registerAction(new CustomActionFactory() {
            @Override
            public ActionDescriptor descriptor() {
                return new ActionDescriptor(CRASH, List.of(), false);
            }

            @Override
            public boolean execute(JsonObject params, MachineActions machine) {
                throw new IllegalStateException("the test addon's action broke on purpose");
            }
        });
    }

    /** A plain amount of mana up to the storage's capacity. */
    static final class ManaStorage implements ExtensionStorage {

        private final long capacity;
        private long amount;

        ManaStorage(long capacity) {
            this.capacity = capacity;
        }

        @Override
        public long amount() {
            return amount;
        }

        @Override
        public long capacity() {
            return capacity;
        }

        @Override
        public Optional<Identifier> substance() {
            return amount > 0 ? Optional.of(MANA) : Optional.empty();
        }

        @Override
        public long insert(Optional<Identifier> substance, long asked, boolean simulate) {
            if (substance.isPresent() && !substance.get().equals(MANA)) {
                return 0;
            }
            long done = Math.min(asked, capacity - amount);
            if (!simulate) {
                amount += done;
            }
            return done;
        }

        @Override
        public long extract(long asked, boolean simulate) {
            long done = Math.min(asked, amount);
            if (!simulate) {
                amount -= done;
            }
            return done;
        }
    }

    private static final class ManaType implements ResourceTypeDefinition {

        private final ResourceTypeDescriptor descriptor = new ResourceTypeDescriptor(MANA, "mana", false, true, List.of(), false,
                TestAddonMod.MOD_ID);

        @Override
        public Identifier id() {
            return MANA;
        }

        @Override
        public ResourceTypeDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public Optional<ResourceStorageFactory> storageFactory() {
            return Optional.of(request -> new ManaStorage(request.capacity()));
        }

        @Override
        public Optional<ResourceCodec> codec() {
            return Optional.of(new ResourceCodec() {
                @Override
                public int version() {
                    return 1;
                }

                @Override
                public Map<String, Object> encode(ExtensionStorage storage) {
                    return Map.of("amount", storage.amount());
                }

                @Override
                public boolean decode(ExtensionStorage target, Map<String, Object> contents, int version) {
                    if (!(contents.get("amount") instanceof Number n)) {
                        return false;
                    }
                    long amount = n.longValue();
                    return amount <= 0 || target.insert(Optional.of(MANA), amount, false) == amount;
                }
            });
        }
    }
}
