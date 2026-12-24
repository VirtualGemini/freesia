package com.freesia.system;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/** One production-only import for architecture tests; never include test fixtures or external libraries. */
final class ProductionClasses {
    private ProductionClasses() {}

    static final JavaClasses production = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(FreesiaSystemConfiguration.class.getPackageName(), "com.freesia.common", "com.freesia.framework");
}
