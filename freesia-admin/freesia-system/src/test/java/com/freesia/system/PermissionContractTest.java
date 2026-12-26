package com.freesia.system;

import com.freesia.framework.security.RequirePermission;
import com.freesia.system.audit.internal.management.dto.LogKind;
import com.tngtech.archunit.core.domain.properties.HasAnnotations;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

class PermissionContractTest {
    @Test
    void productionPermissionReferencesMatchInstalledButtonsInBothDirections() throws IOException {
        var used = new TreeSet<String>();
        var reader = ClassFile.of();
        for (var type : ProductionClasses.production) {
            if (!type.getName().startsWith("com.freesia.system.")) continue;
            collectAnnotation(type, used);
            type.getMethods().forEach(method -> collectAnnotation(method, used));

            // Inspect executable loads, not the constant pool: unused fields, SQL text and
            // comments must not keep a deleted action alive. javac folds constant prefixes.
            try (var file = getClass().getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
                for (var method : reader.parse(file.readAllBytes()).methods()) {
                    if (method.code().isEmpty()) continue;
                    String location = type.getName() + "." + method.methodName();
                    for (var element : method.code().get()) collectReference(element, location, used);
                }
            }
        }
        assertThat(used).as("backend references vs installed button codes")
                .containsExactlyInAnyOrderElementsOf(PermissionContract.pagesByButton().keySet());
    }

    private static void collectReference(CodeElement element, String location, Set<String> used) {
        if (element instanceof ConstantInstruction load && load.constantValue() instanceof String value
                && isPermission(value) && !value.endsWith(":")) {
            used.add(value);
        }
        if (element instanceof InvokeInstruction call && call.owner().asInternalName().equals(LOG_KIND)) {
            for (var kind : LogKind.values()) {
                switch (call.name().stringValue()) {
                    case "queryPermission" -> used.add(kind.queryPermission());
                    case "archivePermission" -> used.add(kind.archivePermission());
                }
            }
        }
        if (element instanceof InvokeDynamicInstruction dynamic && !location.equals(LogKind.class.getName() + ".auditAction")) {
            for (var arg : dynamic.bootstrapArgs()) {
                if (arg instanceof String recipe && isPermission(recipe)) {
                    throw new AssertionError("Untracked dynamic permission in " + location + ": " + recipe);
                }
            }
        }
    }

    private static final String LOG_KIND = LogKind.class.getName().replace('.', '/');

    private static boolean isPermission(String value) {
        return value.startsWith("system:") || value.startsWith("settings:");
    }

    private static void collectAnnotation(HasAnnotations<?> element, Set<String> used) {
        element.tryGetAnnotationOfType(RequirePermission.class).ifPresent(rule -> used.add(rule.value()));
    }
}
