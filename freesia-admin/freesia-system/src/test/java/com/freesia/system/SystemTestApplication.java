package com.freesia.system;

import com.freesia.system.file.api.ReconcileFileOperationsCommand;
import com.freesia.system.iam.api.BootstrapAdministratorCommand;
import com.freesia.system.iam.api.RotateTotpKeysCommand;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.modulith.Modulithic;

/** Runs system integration tests without a dependency on the executable server module. */
@SpringBootApplication
@Import(FreesiaSystemConfiguration.class)
@Modulithic(systemName = "Freesia Admin")
public class SystemTestApplication {
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("reconcile-file-operations")) {
            ReconcileFileOperationsCommand.run(SystemTestApplication.class, args);
            return;
        }
        if (args.length > 0 && args[0].equals("rotate-totp-keys")) {
            RotateTotpKeysCommand.run(SystemTestApplication.class, args);
            return;
        }
        if (args.length > 0 && args[0].equals("bootstrap-admin")) {
            BootstrapAdministratorCommand.run(SystemTestApplication.class, args);
            return;
        }
        SpringApplication.run(SystemTestApplication.class, args);
    }
}
