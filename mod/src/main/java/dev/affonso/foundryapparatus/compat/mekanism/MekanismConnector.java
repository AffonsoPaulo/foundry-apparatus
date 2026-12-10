package dev.affonso.foundryapparatus.compat.mekanism;

import dev.affonso.foundryapparatus.api.v1.ExtensionStorage;
import dev.affonso.foundryapparatus.api.v1.mc.ExternalConnectorBridge;
import dev.affonso.foundryapparatus.api.v1.mc.FoundryMcExtension;
import dev.affonso.foundryapparatus.api.v1.mc.McExtensionRegistrar;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.platform.neoforge.api.v1.NeoForgeConnectorBindings;
import java.util.List;
import java.util.Optional;
import mekanism.api.Action;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.capabilities.BlockCapability;

/**
 * Spec 004 T009: binds {@code foundry_apparatus:chemical} to Mekanism's chemical handler capability, so Mekanism pressurized
 * tubes, chemical tanks and machines fill and drain a machine's chemical storages. Each face sees the chemical storages it
 * reaches as one tank each; the connections already apply the face's side mode, the storage direction and the per-tick budget.
 * Loaded only when Mekanism is installed.
 */
public final class MekanismConnector implements FoundryMcExtension {

    /** Mekanism's own capability, by name (NeoForge hands back the instance Mekanism created). */
    static final BlockCapability<IChemicalHandler, Direction> CHEMICAL =
            BlockCapability.createSided(ResourceLocation.fromNamespaceAndPath("mekanism", "chemical_handler"), IChemicalHandler.class);

    @Override
    public void register(McExtensionRegistrar registrar) {
        registrar.bindConnector(MekanismChemicalType.ID, NeoForgeConnectorBindings.forCapability(CHEMICAL, Handler::new));
        MekanismRecipeImports.register(); // recipe_import of Mekanism's item machines (T046)
        registrar.bindPresentation(MekanismChemicalType.ID, new MekanismChemicalPresentation()); // each chemical's name, icon and tint
    }

    /** The chemical storages one face reaches, as Mekanism tanks. */
    static final class Handler implements IChemicalHandler {

        private final List<ExternalConnectorBridge.Connection> tanks;

        Handler(List<ExternalConnectorBridge.Connection> tanks) {
            this.tanks = tanks;
        }

        private ExtensionStorage tank(int index) {
            return index >= 0 && index < tanks.size() ? tanks.get(index).storage() : null;
        }

        static Optional<Identifier> idOf(ChemicalStack stack) {
            return stack.getChemicalHolder().unwrapKey().map(k -> Identifier.of(k.location().getNamespace(), k.location().getPath()));
        }

        static ChemicalStack stackOf(Optional<Identifier> substance, long amount) {
            if (substance.isEmpty() || amount <= 0) {
                return ChemicalStack.EMPTY;
            }
            Identifier id = substance.get();
            return MekanismAPI.CHEMICAL_REGISTRY.getHolder(ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path()))
                    .filter(h -> !h.is(MekanismAPI.EMPTY_CHEMICAL_KEY))
                    .map(h -> new ChemicalStack(h, amount)).orElse(ChemicalStack.EMPTY);
        }

        @Override
        public int getChemicalTanks() {
            return tanks.size();
        }

        @Override
        public ChemicalStack getChemicalInTank(int index) {
            ExtensionStorage tank = tank(index);
            return tank == null ? ChemicalStack.EMPTY : stackOf(tank.substance(), tank.amount());
        }

        /** Tanks change only through insert and extract, so every rule of the face applies; direct sets are refused. */
        @Override
        public void setChemicalInTank(int index, ChemicalStack stack) {
        }

        @Override
        public long getChemicalTankCapacity(int index) {
            ExtensionStorage tank = tank(index);
            return tank == null ? 0 : tank.capacity();
        }

        /** Like Mekanism's own tanks, whether the tank could ever take this chemical, whatever it holds now. */
        @Override
        public boolean isValid(int index, ChemicalStack stack) {
            return tank(index) != null && !stack.isEmpty() && tanks.get(index).canInsert();
        }

        @Override
        public ChemicalStack insertChemical(int index, ChemicalStack stack, Action action) {
            ExtensionStorage tank = tank(index);
            if (tank == null || stack.isEmpty()) {
                return stack;
            }
            long added = tank.insert(idOf(stack), stack.getAmount(), action.simulate());
            return added <= 0 ? stack : added >= stack.getAmount() ? ChemicalStack.EMPTY : stack.copyWithAmount(stack.getAmount() - added);
        }

        @Override
        public ChemicalStack extractChemical(int index, long amount, Action action) {
            ExtensionStorage tank = tank(index);
            if (tank == null || amount <= 0) {
                return ChemicalStack.EMPTY;
            }
            ChemicalStack kind = stackOf(tank.substance(), 1);
            if (kind.isEmpty()) {
                return ChemicalStack.EMPTY; // a chemical Mekanism no longer knows stays in the tank, never destroyed
            }
            long removed = tank.extract(amount, action.simulate());
            return removed <= 0 ? ChemicalStack.EMPTY : kind.copyWithAmount(removed);
        }
    }
}
