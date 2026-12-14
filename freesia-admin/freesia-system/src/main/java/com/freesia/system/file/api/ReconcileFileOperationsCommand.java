package com.freesia.system.file.api;

import com.freesia.system.file.internal.storage.service.ReconcileFileOperations;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;

import java.util.ArrayList;
import java.util.UUID;

/** Offline, explicitly scoped operator command. Elapsed time is not evidence of writer exit. */
public final class ReconcileFileOperationsCommand {
    private ReconcileFileOperationsCommand() {}

    public static void run(Class<?> application, String[] arguments) {
        var configuration = new ArrayList<String>();
        String id = null;
        boolean stopped = false;
        for (int i = 1; i < arguments.length; i++) {
            String arg = arguments[i];
            if (arg.startsWith("--config-id=") && id == null) id = arg.substring("--config-id=".length());
            else if (arg.equals("--confirm-writers-stopped") && !stopped) stopped = true;
            else if (arg.startsWith("--config-id") || arg.startsWith("--confirm-writers-stopped")) throw usage();
            else configuration.add(arg);
        }
        if (!stopped || id == null || id.length() != 36) throw usage();
        UUID config = UUID.fromString(id);
        var app = new SpringApplication(application);
        app.setWebApplicationType(WebApplicationType.NONE);
        try (var context = app.run(configuration.toArray(String[]::new))) {
            var result = context.getBean(ReconcileFileOperations.class).run(config);
            System.out.printf("File recovery: cleaned=%d retryable=%d failed=%d%n",
                    result.cleaned(), result.retryable(), result.failed());
            if (result.failed() > 0) throw new IllegalStateException("Check storage and audit records before retrying");
        }
    }

    private static IllegalArgumentException usage() {
        return new IllegalArgumentException("Provide one --config-id=<uuid> and --confirm-writers-stopped");
    }
}
