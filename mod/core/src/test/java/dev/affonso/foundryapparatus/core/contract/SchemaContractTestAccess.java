package dev.affonso.foundryapparatus.core.contract;

import com.networknt.schema.SchemaRegistry;

/** The local schema registry, for tests in other packages. */
public final class SchemaContractTestAccess {

    public static final String ID_BASE = SchemaContractTest.ID_BASE;

    private SchemaContractTestAccess() {
    }

    public static SchemaRegistry registry() {
        return SchemaContractTest.registry();
    }
}
