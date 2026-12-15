/** Accounts, authentication (sign-in policy, verification rules, MFA), roles, menus and authorization. */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {"notification::api", "file::api", "audit::api"})
package com.freesia.system.iam;
