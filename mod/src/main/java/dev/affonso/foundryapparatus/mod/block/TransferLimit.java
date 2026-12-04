package dev.affonso.foundryapparatus.mod.block;

/**
 * What automation may still move through one storage in the current game tick, in the storage's JSON unit (items,
 * millibuckets, FE, experience points). Shared by every face and hatch of the machine; recipes and the screen never spend it.
 */
public interface TransferLimit {

    TransferLimit NONE = new TransferLimit() {
        @Override
        public long allowIn(long wanted) {
            return wanted;
        }

        @Override
        public void spentIn(long amount) {
        }

        @Override
        public long allowOut(long wanted) {
            return wanted;
        }

        @Override
        public void spentOut(long amount) {
        }
    };

    /** How much of {@code wanted} may go in now. */
    long allowIn(long wanted);

    /** Records what actually went in (never called for simulations). */
    void spentIn(long amount);

    /** How much of {@code wanted} may come out now. */
    long allowOut(long wanted);

    /** Records what actually came out (never called for simulations). */
    void spentOut(long amount);
}
