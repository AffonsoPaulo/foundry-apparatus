package dev.affonso.foundryapparatus.api.v1;

/** What logic action extensions can change on the machine running them, on top of reading it. */
public interface MachineActions extends MachineView {

    /**
     * Sets a number variable, clamped to its declared range.
     *
     * @param name the variable name
     * @param value the new value
     * @return {@code false} when the machine has no such number variable
     */
    boolean setVariable(String name, double value);

    /**
     * Fires the machine's {@code custom_event} trigger with this event name.
     *
     * @param event the event name
     */
    void emitEvent(String event);
}
