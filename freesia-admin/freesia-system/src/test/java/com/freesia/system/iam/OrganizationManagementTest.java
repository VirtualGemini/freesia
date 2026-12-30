package com.freesia.system.iam;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.OperationAuditProbe;
import com.freesia.system.SystemTestApplication;
import com.freesia.system.TestInfrastructure;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(OrganizationManagementTest.AuditFault.class)
@DirtiesContext
class OrganizationManagementTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ENV.register(registry);
    }
    @Autowired JdbcClient database;
    @Autowired com.freesia.framework.security.DataScope scopes;
    @LocalServerPort int port;
    @TempDir static Path temporary;
    final HttpClient client = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    String token;
    @Import(OperationAuditProbe.Configuration.class)
    @TestConfiguration
    static class AuditFault implements OperationAuditProbe {
        static volatile boolean failSuccess;
        static volatile boolean failFailure;
        static volatile String heldAction;
        static volatile java.util.concurrent.CountDownLatch entered;
        static volatile java.util.concurrent.CountDownLatch release;
        @Override public void beforeOperation(OperationAudit event) {
            if(event.success()&&failSuccess||!event.success()&&failFailure)throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
            if(event.success()&&event.action().equals(heldAction)&&entered!=null) {
                entered.countDown();
                try {
                    if(!release.await(10,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("Audit test timeout");
                } catch(InterruptedException interrupted) {
                    Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);
                }
            }
        }
    }

    @BeforeAll
    void signInThroughThePublicInitializationAndLoginFlows() throws Exception {
        Path secret = temporary.resolve("initial-password");
        Files.writeString(secret, "Organization-initial-password!");
        Path output = temporary.resolve("bootstrap.log");
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(), "bootstrap-admin", "--username=organization-owner",
                "--password-file=" + secret, "--spring.datasource.url=" + ENV.url(),
                "--spring.datasource.username=" + ENV.username(),
                "--spring.datasource.password=" + ENV.password(),
                "--spring.data.redis.host=" + ENV.redisHost(),
                "--spring.data.redis.port=" + ENV.redisPort(),
                "--spring.data.redis.database=" + ENV.redisDatabase(), "--spring.main.banner-mode=off");
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        assertThat(process.waitFor(40, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(Files.readString(output)).isZero();
        var login = call("POST", "/api/auth/login", null,
                "{\"userName\":\"organization-owner\",\"password\":\"Organization-initial-password!\"}");
        assertThat(login.statusCode()).isEqualTo(200);
        token = json.readTree(login.body()).path("data").path("token").asString();
    }

    @Test
    void theInitializedOwnerHasTheExclusiveRootAndCanCreateAnOrganizationWithoutAStatus() throws Exception {
        var response = call("GET", "/api/organization/tree", token, null);
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode root = json.readTree(response.body()).path("data").get(0);
        assertThat(root.path("root").asBoolean()).isTrue();
        assertThat(UUID.fromString(root.path("id").asString()).version()).isEqualTo(7);
        assertThat(root.has("enabled")).isFalse();
        assertThat(root.has("status")).isFalse();
        var info = json.readTree(call("GET", "/api/account/info", token, null).body()).path("data");
        assertThat(info.path("organizationId").asString()).isEqualTo(root.path("id").asString());
        var created = call("POST", "/api/organization", token,
                "{\"parentId\":\"" + root.path("id").asString()
                        + "\",\"code\":\"RESEARCH\",\"name\":\"Research\",\"remark\":null,\"sort\":10}");
        assertThat(created.statusCode()).isEqualTo(200);
        String id = json.readTree(created.body()).path("data").asString();
        assertThat(database.sql("""
                SELECT o.creator_id=a.id AND o.creator_name=a.username AND a.creator_name='System' AND a.creator_id IS NULL
                FROM freesia.sys_organization o CROSS JOIN freesia.sys_account a
                WHERE o.id=? AND a.username='organization-owner'
                """).param(UUID.fromString(id)).query(Boolean.class).single()).isTrue();
        var tree = call("GET", "/api/organization/tree", token, null);
        assertThat(tree.body()).doesNotContain("creatorId", "creatorName", "creator_id", "creator_name");
        assertThat(tree.body()).contains(id, "\"name\":\"Research\"").doesNotContain("\"enabled\"", "\"status\"");
    }

    @Test
    void theOwnerCanViewTheBuiltInRoleWithoutMakingItAssignable() throws Exception {
        var response = call("GET", "/api/role/list?roleCode=R_SUPER", token, null);
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode ownerRole = null;
        for (JsonNode role : json.readTree(response.body()).path("data").path("records")) {
            if ("R_SUPER".equals(role.path("roleCode").asString())) ownerRole = role;
        }
        assertThat(ownerRole).as("The owner's built-in role must be visible in role management").isNotNull();
        assertThat(call("GET", "/api/role/" + ownerRole.path("roleId").asString(), token, null).statusCode())
                .isEqualTo(200);
        assertThat(call("GET", "/api/role/options", token, null).body()).doesNotContain("R_SUPER");
        assertThat(call("PUT", "/api/role/" + ownerRole.path("roleId").asString() + "/status", token,
                "{\"enabled\":false}").statusCode()).isEqualTo(403);
        String target = createAccount("owner-role-protection", null);
        assertThat(database.sql("""
                SELECT a.creator_id=owner.id AND a.creator_name=owner.username
                       AND p.creator_id=owner.id AND p.creator_name=owner.username
                FROM freesia.sys_account a JOIN freesia.sys_profile p ON p.account_id=a.id
                CROSS JOIN freesia.sys_account owner WHERE a.id=? AND owner.username='organization-owner'
                """).param(UUID.fromString(target)).query(Boolean.class).single()).isTrue();
        String roleId = ownerRole.path("roleId").asString();
        assertThat(assign(token, target, List.of(roleId), List.of()).statusCode()).isEqualTo(403);
        String owner = json.readTree(call("GET", "/api/account/info", token, null).body())
                .path("data").path("accountId").asString();
        assertThat(assign(token, owner, List.of(), List.of(roleId)).statusCode()).isEqualTo(403);
        String ordinary = createRole("OWNER_OPTIONAL", "SELF", List.of("system:organization:query"));
        assertThat(accountPage(token, "/api/role/options?accountId=" + owner).toString())
                .contains(ordinary).doesNotContain(roleId);
        assertThat(assign(token, owner, List.of(ordinary), List.of()).statusCode()).isEqualTo(200);
        assertThat(assign(token, owner, List.of(), List.of(ordinary)).statusCode()).isEqualTo(200);
        assertThat(accountPage(token, "/api/account/" + owner + "/detail-card").at("/account/roleCodes"))
                .isEqualTo(json.readTree("[\"R_SUPER\"]"));
    }

    @Test
    void permissionOptionsKeepManagementActionsUnderTheirMenu() throws Exception {
        var response = call("GET", "/api/role/permission-options", token, null);
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode nodes = json.readTree(response.body()).path("data");
        for (String capability : List.of("Account", "Role", "Organization")) {
            String menuId = "";
            for (JsonNode node : nodes) {
                if (capability.equals(node.path("name").asString())) {
                    assertThat(node.path("menuType").asString()).isEqualTo("menu");
                    menuId = node.path("id").asString();
                }
            }
            assertThat(menuId).isNotBlank();
            for (JsonNode node : nodes) {
                if (node.path("authMark").asString().startsWith("system:" + capability.toLowerCase(java.util.Locale.ROOT) + ":")
                        && !menuId.equals(node.path("id").asString())) {
                    assertThat(node.path("menuType").asString()).isEqualTo("button");
                    assertThat(node.path("parentId").asString()).as(node.path("name").asString()).isEqualTo(menuId);
                }
            }
        }
    }

    @Test
    void anAuthenticatedAccountCanSwitchAndPersistItsOwnLanguageWithoutManagementPermissions() throws Exception {
        String account = createAccount("language-preference", null);
        String access = access("language-preference", "x");
        for (String language : List.of("en", "zh")) {
            var response = call("PUT", "/api/account/language", access, "{\"language\":\"" + language + "\"}");
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            var info = json.readTree(call("GET", "/api/account/info", access, null).body()).path("data");
            assertThat(info.path("language").asString()).isEqualTo(language);
        }
        assertThat(call("PUT", "/api/account/language", access, "{\"language\":\"fr\"}").statusCode()).isEqualTo(400);
        assertThat(call("PUT", "/api/account/language", access, "{\"language\":null}").statusCode()).isEqualTo(400);
        assertThat(call("PUT", "/api/account/language", null, "{\"language\":\"en\"}").statusCode()).isEqualTo(401);
        var owner = json.readTree(call("GET", "/api/account/info", token, null).body()).path("data");
        assertThat(owner.path("accountId").asString()).isNotEqualTo(account);
        assertThat(owner.path("language").asString()).isEqualTo("zh");
    }

    @Test
    void accountCreationCanBindAnInitialRoleWithoutFailingOnImmutableRoleLists() throws Exception {
        String role = createRole("INITIAL_BINDING", "SELF", List.of("system:account:query"));
        var created = call("POST", "/api/account", token,
                "{\"username\":\"initial-role-member\",\"password\":\"x\",\"roleIds\":[\"" + role + "\"]}");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        String account = json.readTree(created.body()).path("data").asString();
        var detail = json.readTree(call("GET", "/api/account/" + account + "/detail-card", token, null).body());
        assertThat(detail.path("data").path("account").path("roles").get(0).path("roleId").asString()).isEqualTo(role);
        assertThat(call("GET", "/api/account/list", access("initial-role-member", "x"), null).statusCode()).isEqualTo(200);
    }

    @Test
    void organizationEditsProtectTheRootAndRejectCyclesAndReferencedDeletion() throws Exception {
        String root = json.readTree(call("GET", "/api/organization/tree", token, null).body()).path("data").get(0).path("id").asString();
        String parent = json.readTree(call("POST", "/api/organization", token, "{\"parentId\":\"" + root
                + "\",\"code\":\"OPERATIONS\",\"name\":\"Operations\",\"sort\":0}").body()).path("data").asString();
        String child = json.readTree(call("POST", "/api/organization", token, "{\"parentId\":\"" + parent
                + "\",\"code\":\"SUPPORT\",\"name\":\"Support\",\"sort\":0}").body()).path("data").asString();
        assertThat(call("PUT", "/api/organization/" + parent, token, "{\"parentId\":\"" + child
                + "\",\"code\":\"OPERATIONS\",\"name\":\"Operations\",\"sort\":0}").statusCode()).isEqualTo(409);
        assertThat(call("DELETE", "/api/organization/" + parent, token, null).statusCode()).isEqualTo(409);
        assertThat(call("DELETE", "/api/organization/" + root, token, null).statusCode()).isEqualTo(403);
        assertThat(call("PUT", "/api/organization/" + root, token,
                "{\"parentId\":null,\"code\":\"OTHER\",\"name\":\"Headquarters\",\"sort\":0}").statusCode()).isEqualTo(403);
        assertThat(call("PUT", "/api/organization/" + root, token,
                "{\"parentId\":null,\"code\":\"ROOT\",\"name\":\"Headquarters\",\"remark\":\"Owner only\",\"sort\":0}")
                .statusCode()).isEqualTo(200);
        assertThat(call("DELETE", "/api/organization/" + child, token, null).statusCode()).isEqualTo(200);
        assertThat(call("DELETE", "/api/organization/" + parent, token, null).statusCode()).isEqualTo(200);
    }

    @Test
    void customRolesExposeMenuPermissionsAndOneOptionalDataScope() throws Exception {
        var catalog = call("GET", "/api/role/permission-options", token, null);
        assertThat(catalog.statusCode()).isEqualTo(200);
        JsonNode nodes = json.readTree(catalog.body()).path("data");
        String query = "";
        for (JsonNode node : nodes) if ("system:account:query".equals(node.path("authMark").asString())) {
            query = node.path("id").asString();
        }
        assertThat(query).isNotBlank();
        String role = createRole("READER", "SELF", List.of("system:account:query"));
        var detail = call("GET", "/api/role/" + role, token, null);
        assertThat(detail.statusCode()).isEqualTo(200);
        JsonNode data = json.readTree(detail.body()).path("data");
        assertThat(data.path("dataScope").asString()).isEqualTo("SELF");
        assertThat(data.path("menuIds").get(0).asString()).isEqualTo(query);
        assertThat(data.has("grantMenuIds")).isFalse();
        assertThat(data.has("level")).isFalse();
        assertThat(data.has("organizationId")).isFalse();
        assertThat(call("GET", "/api/role/list?current=1&size=10", token, null).body()).contains(role, "READER");
    }

    @Test
    void anAccountMayHaveNoRolesAndTheInitialPasswordIsNotTrimmedOrStrengthChecked() throws Exception {
        var created = call("POST", "/api/account", token,
                "{\"username\":\"zero-roles\",\"password\":\" 1 \",\"organizationId\":null,\"remark\":\"New colleague\",\"roleIds\":[]}");
        assertThat(created.statusCode()).isEqualTo(200);
        String id = json.readTree(created.body()).path("data").asString();
        assertThat(call("GET", "/api/account/list?username=zero-roles", token, null).body()).contains(id, "New colleague");
        var detail = call("GET", "/api/account/" + id + "/detail-card", token, null);
        assertThat(detail.statusCode()).isEqualTo(200);
        assertThat(detail.body()).doesNotContain("passwordHash", " 1 ");
        var login = call("POST", "/api/auth/login", null, "{\"userName\":\"zero-roles\",\"password\":\" 1 \"}");
        assertThat(login.statusCode()).isEqualTo(200);
        String access = json.readTree(login.body()).path("data").path("token").asString();
        assertThat(call("GET", "/api/account/info", access, null).statusCode()).isEqualTo(200);
        assertThat(call("GET", "/api/organization/tree", access, null).statusCode()).isEqualTo(403);
        assertThat(call("POST", "/api/account", token,
                "{\"username\":\"zero-roles\",\"password\":\"x\",\"roleIds\":[]}").statusCode()).isEqualTo(409);
    }

    @Test
    void assignmentIsGlobalAndReversibleWithoutChangingOtherRoles() throws Exception {
        String root = json.readTree(call("GET", "/api/organization/tree", token, null).body()).path("data").get(0).path("id").asString();
        String research = createOrganization(root, "DELEGATION", "Delegation");
        String finance = createOrganization(root, "FINANCE", "Finance");
        String hrRole = createRole("HR", "ORG", List.of("system:account:query", "system:account:assign-role",
                "system:role:query", "system:role:create", "system:role:update", "system:organization:query"));
        String hr = createAccount("hr-officer", research);
        String target = createAccount("research-member", research);
        String outsider = createAccount("finance-member", finance);
        assertThat(assign(token, hr, List.of(hrRole), List.of()).statusCode()).isEqualTo(200);
        String hrAccess = access("hr-officer", "x");
        var hrList = call("GET", "/api/account/list", hrAccess, null);
        assertThat(hrList.body()).contains("research-member", "finance-member", "organization-owner");
        String reader = createRole("TEAM_VIEW", "ORG", List.of("system:organization:query"));
        assertThat(assign(hrAccess, target, List.of(reader), List.of()).statusCode()).isEqualTo(200);
        assertThat(assign(hrAccess, outsider, List.of(reader), List.of()).statusCode()).isEqualTo(200);
        String targetAccess = access("research-member", "x");
        var visible = call("GET", "/api/organization/tree", targetAccess, null);
        assertThat(visible.statusCode()).isEqualTo(200);
        assertThat(visible.body()).contains(research, finance, root);
        assertThat(assign(hrAccess, target, List.of(), List.of(reader)).statusCode()).isEqualTo(200);
        assertThat(call("GET", "/api/organization/tree", targetAccess, null).statusCode()).isEqualTo(403);
    }

    @Test
    void organizationTransferKeepsRolesAndDoesNotRequireAnOrganization() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String source=createOrganization(root,"HR_DEPT","Human resources");
        String destination=createOrganization(root,"PRODUCT","Product");
        String transferRole=createRole("TRANSFER","ALL",List.of("system:account:query","system:account:transfer"));
        String readerRole=createRole("RELATIVE","ORG",List.of("system:organization:query"));
        String member=createAccount("moving-member",source);
        String editorRole=createRole("PROFILE_ONLY","ALL",List.of("system:account:query","system:account:update"));
        String editor=createAccount("profile-only-editor",source);
        assertThat(assign(token,editor,List.of(editorRole),List.of()).statusCode()).isEqualTo(200);
        String editorAccess=access("profile-only-editor","x");
        assertThat(call("PUT","/api/account/"+member+"/organization",editorAccess,
                "{\"organizationId\":\""+destination+"\"}").statusCode()).isEqualTo(403);
        assertThat(json.readTree(call("GET","/api/account/"+member+"/detail-card",token,null).body())
                .path("data").path("account").path("organizationId").asString()).isEqualTo(source);
        assertThat(assign(token,member,List.of(readerRole),List.of()).statusCode()).isEqualTo(200);
        String mover=createAccount("moving-hr",source);
        assertThat(assign(token,mover,List.of(transferRole),List.of()).statusCode()).isEqualTo(200);
        String hr=access("moving-hr","x");
        assertThat(call("PUT","/api/account/"+member+"/organization",hr,"{\"organizationId\":null}").statusCode()).isEqualTo(200);
        assertThat(call("PUT","/api/account/"+mover+"/organization",hr,"{\"organizationId\":\""+destination+"\"}").statusCode()).isEqualTo(200);
        assertThat(call("PUT","/api/account/"+member+"/organization",hr,"{\"organizationId\":\""+destination+"\"}").statusCode()).isEqualTo(200);
        var detail=json.readTree(call("GET","/api/account/"+member+"/detail-card",token,null).body()).path("data");
        assertThat(detail.path("account").path("organizationId").asString()).isEqualTo(destination);
        assertThat(detail.path("account").path("roles").get(0).path("roleId").asString()).isEqualTo(readerRole);
        assertThat(call("PUT","/api/account/"+member+"/organization",hr,"{\"organizationId\":\""+root+"\"}").statusCode()).isEqualTo(403);
        assertThat(call("PUT","/api/account/"+member,hr,
                "{\"username\":\"moving-member\",\"organizationId\":\""+source+"\"}").statusCode()).isEqualTo(400);
    }

    @Test
    void organizationlessAccountsKeepGlobalAccessButHaveAnEmptyRelativeRange() throws Exception {
        String account=createAccount("role-context",null);
        String selfRole=createRole("NULL_SELF","SELF",List.of("system:account:query"));
        assertThat(assign(token,account,List.of(selfRole),List.of()).statusCode()).isEqualTo(200);
        var changed=call("PUT","/api/role/"+selfRole+"/permissions",token,rights("ORG",
                List.of(permission("system:account:query"))));
        assertThat(changed.statusCode()).isEqualTo(200);
        var range = scopes.resolve(UUID.fromString(account), "system:account:query");
        assertThat(range.allows(UUID.fromString(account), null)).isFalse();
        assertThat(accountPage(access("role-context", "x"), "/api/account/list").path("total").asInt()).isGreaterThan(1);
        String builtIn=json.readTree(call("GET","/api/account/info",token,null).body()).path("data").path("accountId").asString();
        assertThat(assign(token,builtIn,List.of(),List.of(selfRole)).statusCode()).isEqualTo(200);
        assertThat(call("GET","/api/role/options",token,null).body()).doesNotContain("R_SUPER","roleLevel");
    }

    @Test
    void creationAndMetadataCannotGrantPermissionsOrChangeScope() throws Exception {
        String administrator=createRole("LIMITED_ADMIN","SELF",List.of("system:role:query","system:role:update","system:role:create"));
        String actor=createAccount("limited-admin",null);
        assertThat(assign(token,actor,List.of(administrator),List.of()).statusCode()).isEqualTo(200);
        String excess=createRole("EXCESS","ALL",List.of("system:organization:query"));
        String limited=access("limited-admin","x");
        assertThat(call("GET","/api/role/list",limited,null).body()).contains(excess,"EXCESS");
        assertThat(call("GET","/api/role/list?roleCode=R_SUPER",limited,null).body()).contains("R_SUPER");
        assertThat(call("GET","/api/role/"+excess,limited,null).statusCode()).isEqualTo(200);
        assertThat(call("GET", "/api/role/permission-options", limited, null).statusCode()).isEqualTo(403);
        assertThat(call("GET", "/api/organization/options?permission=system:role:create", limited, null).statusCode()).isEqualTo(403);
        String metadata = roleInput("GLOBAL_CREATED");
        String input = rights("ALL", List.of(permission("system:account:update")));
        String mixed = metadata.substring(0, metadata.length() - 1) + "," + input.substring(1);
        assertThat(call("POST", "/api/role", limited, mixed).statusCode()).isEqualTo(400);
        assertThat(call("POST", "/api/role", token, mixed).statusCode()).isEqualTo(400);
        var created = call("POST", "/api/role", limited, metadata);
        assertThat(created.statusCode()).isEqualTo(200);
        String id = json.readTree(created.body()).path("data").asString();
        String path = "/api/role/" + id;
        var empty = accountPage(limited, path);
        assertThat(empty.path("dataScope").asString()).isEqualTo("SELF");
        assertThat(empty.path("menuIds").size()).isZero();
        assertThat(empty.path("customOrganizationIds").size()).isZero();
        assertThat(assign(limited, actor, List.of(id), List.of()).statusCode()).isEqualTo(403);
        assertThat(call("PUT", path, token, mixed).statusCode()).isEqualTo(400);
        assertThat(call("PUT", path + "/permissions", limited, input).statusCode()).isEqualTo(403);
        assertThat(call("PUT", path + "/permissions", token, mixed).statusCode()).isEqualTo(400);
        assertThat(call("PUT", path + "/permissions", token, rights("ALL", List.of(UUID.randomUUID().toString()))).statusCode()).isEqualTo(400);
        assertThat(call("PUT", path + "/permissions", token, input).statusCode()).isEqualTo(200);
        assertThat(call("PUT", path, limited, metadata).statusCode()).isEqualTo(200);
        var configured = accountPage(limited, path);
        assertThat(configured.path("dataScope").asString()).isEqualTo("ALL");
        assertThat(configured.path("menuIds")).isEqualTo(json.readTree(input).path("menuIds"));
    }

    @Test
    void aRoleAssignerCanBindAndUnbindAcrossOrganizations() throws Exception {
        String root = json.readTree(call("GET", "/api/organization/tree", token, null).body()).path("data").get(0).path("id").asString();
        String here = createOrganization(root, "ROLE_HERE", "Here");
        String there = createOrganization(root, "ROLE_THERE", "There");
        String assigner = createRole("ASSIGN_ANY", "ALL", List.of("system:account:assign-role"));
        String reader = createRole("READ_HERE", "ORG", List.of("system:organization:query"));
        String actor = createAccount("assign-local", here);
        String target = createAccount("recipient-elsewhere", there);
        assertThat(assign(token, actor, List.of(assigner), List.of()).statusCode()).isEqualTo(200);
        String limited = access("assign-local", "x");
        assertThat(call("GET", "/api/role/options?accountId=" + target, limited, null).body()).contains(reader);
        assertThat(assign(limited, target, List.of(reader), List.of()).statusCode()).isEqualTo(200);
        String allowed = createRole("NO_PERMISSIONS", "SELF", List.of());
        var revoke = assign(limited, target, List.of(allowed), List.of(reader));
        assertThat(revoke.statusCode()).isEqualTo(200);
        assertThat(call("GET", "/api/account/" + target + "/detail-card", token, null).body())
                .contains(allowed).doesNotContain(reader);
    }

    @Test
    void mixedAssignmentsValidateEveryRoleBeforeChangingMemberships() throws Exception {
        String target = createAccount("batch-assignee", null);
        String active = createRole("BATCH_ACTIVE", "SELF", List.of());
        String disabled = createRole("BATCH_DISABLED", "SELF", List.of());
        assertThat(assign(token, target, List.of(disabled), List.of()).statusCode()).isEqualTo(200);
        assertThat(call("PUT", "/api/role/" + disabled + "/status", token, "{\"enabled\":false}").statusCode()).isEqualTo(200);
        assertThat(assign(token, target, List.of(active, disabled), List.of()).statusCode()).isEqualTo(409);
        assertThat(assign(token, target, List.of(active, UUID.randomUUID().toString()), List.of(disabled)).statusCode())
                .isEqualTo(404);
        String path = "/api/account/" + target + "/detail-card";
        assertThat(call("GET", path, token, null).body()).contains(disabled).doesNotContain(active);
        assertThat(assign(token, target, List.of(active, active), List.of(disabled)).statusCode()).isEqualTo(200);
        assertThat(call("GET", path, token, null).body()).contains(active).doesNotContain(disabled);
    }

    @Test
    void customOrganizationScopesAreExplicitAndAReferencedOrganizationCannotBeDeleted() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String selected=createOrganization(root,"CUSTOM_SCOPE","Selected");
        String child=createOrganization(selected,"CUSTOM_CHILD","Not automatically selected");
        String role = configuredRole("CUSTOM", "CUSTOM_ORGS", List.of(selected), List.of(permission("system:organization:query")));
        String account=createAccount("custom-scope-reader",null);
        assertThat(assign(token,account,List.of(role),List.of()).statusCode()).isEqualTo(200);
        String actor=access("custom-scope-reader","x");
        assertThat(call("GET","/api/organization/tree",actor,null).body()).contains(selected, child,root);
        assertThat(scopes.resolve(UUID.fromString(account), "system:organization:query").organizationIds())
                .containsExactly(UUID.fromString(selected));
        assertThat(call("DELETE","/api/organization/"+child,token,null).statusCode()).isEqualTo(200);
        assertThat(call("DELETE","/api/organization/"+selected,token,null).statusCode()).isEqualTo(409);
    }

    @Test
    void accountQueriesAreGlobalButProfileChangesCannotModifyRolesOrOrganizations() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String visible=createOrganization(root,"VISIBLE","Visible");
        String hidden=createOrganization(root,"HIDDEN","Hidden");
        String reader=createRole("SHARED_READER","ORG",List.of("system:organization:query"));
        String inspector=createRole("INSPECTOR","ORG",List.of("system:role:query","system:account:query","system:account:update"));
        String admin=createAccount("visible-inspector",visible);
        String known=createAccount("visible-member",visible);
        String secret=createAccount("hidden-member",hidden);
        assertThat(assign(token,admin,List.of(inspector),List.of()).statusCode()).isEqualTo(200);
        assertThat(assign(token,known,List.of(reader),List.of()).statusCode()).isEqualTo(200);
        assertThat(assign(token,secret,List.of(reader),List.of()).statusCode()).isEqualTo(200);
        String access=access("visible-inspector","x");
        var list=call("GET","/api/account/list?username=member",access,null);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).contains("visible-member", "hidden-member");
        assertThat(call("PUT","/api/account/"+known,access,"{\"username\":\"visible-member\",\"organizationId\":\""+hidden+"\"}").statusCode()).isEqualTo(400);
        assertThat(call("PUT","/api/account/"+known,access,"{\"username\":\"visible-member\",\"roleCodes\":[]}").statusCode()).isEqualTo(400);
        assertThat(call("PUT","/api/account/"+known,access,"{\"username\":\"visible-member\",\"remark\":\"Updated\",\"nickname\":\"Name\",\"email\":null,\"phone\":null}")
                .statusCode()).isEqualTo(200);
        assertThat(call("GET","/api/account/"+known+"/detail-card",access,null).body()).contains(reader,"Updated");
    }

    @Test
    void onlyActualRoleAssignmentEnablesNavigationAndUse() throws Exception {
        String root = accountPage(token, "/api/organization/tree").get(0).path("id").asString();
        String team = createOrganization(root, "HR_BRANCH", "HR branch");
        String hr = createAccount("delegation-officer", team);
        String view = "system:organization:view";
        String read = "system:organization:query";
        String authority = createRole("HR_DELEGATE", "ORG", List.of("system:account:query", "system:account:assign-role",
                "system:role:create", "system:role:query"));
        assertThat(assign(token, hr, List.of(authority), List.of()).statusCode()).isEqualTo(200);
        String signedIn = access("delegation-officer", "x");
        String navigation = "/api/v3/system/menus/simple";
        String tree = "/api/organization/tree";
        String reader = createRole("HR_BRANCH_READ", "ORG", List.of(view, read));
        assertThat(accountPage(signedIn, navigation).toString()).doesNotContain("/system/organization");
        assertThat(accountPage(signedIn, "/api/account/" + hr + "/detail-card").toString()).doesNotContain(reader);
        assertThat(call("GET", tree, signedIn, null).statusCode()).isEqualTo(403);
        assertThat(assign(signedIn, hr, List.of(reader), List.of()).statusCode()).isEqualTo(200);
        assertThat(accountPage(signedIn, navigation).toString()).contains("/system/organization");
        assertThat(accountPage(signedIn, "/api/account/info").path("buttons").toString()).contains(read);
        assertThat(accountPage(signedIn, tree).toString()).contains(team, root);
        assertThat(assign(signedIn, hr, List.of(), List.of(reader)).statusCode()).isEqualTo(200);
        assertThat(accountPage(signedIn, navigation).toString()).doesNotContain("/system/organization");
        assertThat(call("GET", tree, signedIn, null).statusCode()).isEqualTo(403);
        assertThat(assign(signedIn, hr, List.of(reader), List.of()).statusCode()).isEqualTo(200);
        assertThat(call("PUT", "/api/role/" + reader + "/status", token, "{\"enabled\":false}").statusCode()).isEqualTo(200);
        assertThat(accountPage(signedIn, navigation).toString()).doesNotContain("/system/organization");
        assertThat(accountPage(signedIn, "/api/account/info").path("buttons").toString()).doesNotContain(read);
        assertThat(call("GET", tree, signedIn, null).statusCode()).isEqualTo(403);
    }

    @Test
    void invalidUnauthorizedAndUnauditedProfileChangesLeaveBothAccountAndProfileIntact() throws Exception {
        String root = accountPage(token, "/api/organization/tree").get(0).path("id").asString();
        String team = createOrganization(root, "PROFILE_GUARD", "Local");
        String editor = createAccount("limited-profile-editor", team);
        String view = createRole("ALL_PROFILE_READ", "ALL", List.of("system:account:query"));
        String edit = createRole("LOCAL_PROFILE_WRITE", "ORG", List.of("system:account:update"));
        assertThat(assign(token, editor, List.of(view, edit), List.of()).statusCode()).isEqualTo(200);
        String access = access("limited-profile-editor", "x");
        String owner = accountPage(token, "/api/account/info").path("accountId").asString();
        String other = createAccount("outside-profile", null);
        String changes = "{\"username\":\"unsaved-name\",\"remark\":\"unsaved\",\"company\":\"unsaved\"}";
        for (String id : List.of(owner)) {
            assertThat(call("GET", "/api/account/" + id + "/detail-card", access, null).statusCode()).isEqualTo(200);
            assertThat(call("PUT", "/api/account/" + id, access, changes).statusCode()).isEqualTo(403);
        }
        assertThat(call("PUT", "/api/account/" + other, access, "{\"remark\":\"cross-org\"}").statusCode()).isEqualTo(200);
        String path = "/api/account/" + createAccount("guarded-profile", team);
        var before = accountPage(access, path + "/detail-card");
        for (String bad : List.of("{}", "{\"username\":null}", "{\"gender\":4}", "{\"tags\":[\"12345678901234567\"]}",
                "{\"tags\":[\"1\",\"2\",\"3\",\"4\",\"5\",\"6\",\"7\",\"8\",\"9\",\"10\",\"11\"]}",
                "{\"company\":\"" + "x".repeat(101) + "\",\"remark\":\"changed\"}",
                "{\"avatar\":\"arbitrary\"}", "{\"securityEmail\":\"unknown@example.test\"}", "{\"timeZone\":\"UTC\"}")) {
            assertThat(call("PUT", path, access, bad).statusCode()).as(bad).isEqualTo(400);
        }
        AuditFault.failSuccess = true;
        try {
            assertThat(call("PUT", path, access, changes).statusCode()).isEqualTo(503);
        } finally {
            AuditFault.failSuccess = false;
        }
        assertThat(accountPage(access, path + "/detail-card")).isEqualTo(before);
    }

    @Test
    void aScopedEditorCanMaintainTheWholeProfileWithoutReplacingOtherFieldsOrRoles() throws Exception {
        String root = accountPage(token, "/api/organization/tree").get(0).path("id").asString();
        String team = createOrganization(root, "PROFILE_TEAM", "Support");
        String editor = createAccount("team-profile-editor", team);
        String role = createRole("TEAM_EDITOR", "ORG", List.of("system:account:query", "system:account:update"));
        assertThat(assign(token, editor, List.of(role), List.of()).statusCode()).isEqualTo(200);
        String access = access("team-profile-editor", "x");
        String target = createAccount("team-colleague", team);
        String unrelated = createRole("OTHER_RIGHTS", "ALL", List.of("system:organization:query"));
        assertThat(assign(token, target, List.of(unrelated), List.of()).statusCode()).isEqualTo(200);
        String path = "/api/account/" + target;
        var update = call("PUT", path, access, """
                {"username":"colleague-new","remark":"office","nickname":"路","realName":"林路",
                 "email":"lin@example.test","phone":"office desk","address":"杭州","gender":2,
                 "introduction":" Maintains docs. ","signature":"你好","company":"Freesia","position":"编辑",
                 "tags":[" 写作 ","写作","","资料"]}
                """);
        assertThat(update.statusCode()).as(update.body()).isEqualTo(200);
        var card = accountPage(access, path + "/detail-card");
        assertThat(card.path("header").path("realName").asString()).isEqualTo("林路");
        assertThat(card.path("profile")).isEqualTo(json.readTree("""
                {"nickname":"路","realName":"林路","displayEmail":"lin@example.test","displayMobile":"office desk",
                 "address":"杭州","gender":2,"introduction":"Maintains docs.","signature":"你好",
                 "company":"Freesia","position":"编辑","tags":["写作","资料"]}
                """));
        String colleague = access("colleague-new", "x");
        var own = accountPage(colleague, "/api/account/detail");
        assertThat(own.path("realName").asString()).isEqualTo("林路");
        assertThat(own.path("tags")).isEqualTo(json.readTree("[\"写作\",\"资料\"]"));
        assertThat(own.path("securityEmail").isNull()).isTrue();
        assertThat(call("PUT", "/api/account/profile", colleague, "{\"company\":\"New company\"}").statusCode()).isEqualTo(200);
        assertThat(call("PUT", path, access, """
                {"username":"colleague-new","gender":null,"tags":[],"address":"  ","signature":null}
                """).statusCode()).isEqualTo(200);
        var reread = accountPage(access, path + "/detail-card");
        assertThat(reread.path("account").path("remark").asString()).isEqualTo("office");
        assertThat(reread.path("account").path("roles").get(0).path("roleId").asString()).isEqualTo(unrelated);
        var profile = reread.path("profile");
        assertThat(profile.path("company").asString()).isEqualTo("New company");
        assertThat(profile.path("nickname").asString()).isEqualTo("路");
        assertThat(profile.path("tags")).isEqualTo(json.readTree("[]"));
        for (String field : List.of("address", "gender", "signature")) assertThat(profile.path(field).isNull()).as(field).isTrue();
    }

    @Test
    void failedSuccessAuditRollsBackTheBusinessChangeAndFailureAuditPreservesTheOriginalError() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String organization=createOrganization(root,"AUDIT","Before");
        try {
            AuditFault.failSuccess=true;
            var result=call("PUT","/api/organization/"+organization,token,
                    "{\"parentId\":\""+root+"\",\"code\":\"AUDIT\",\"name\":\"Must roll back\",\"sort\":0}");
            assertThat(result.statusCode()).isEqualTo(503);
        } finally { AuditFault.failSuccess=false; }
        assertThat(call("GET","/api/organization/tree",token,null).body()).contains("\"name\":\"Before\"").doesNotContain("Must roll back");
        var observations=call("GET","/api/log/operation/observations?targetId="+organization,token,null);
        assertThat(observations.statusCode()).isEqualTo(200);
        assertThat(observations.body()).contains("system:organization:update","\"success\":false","SERVICE_UNAVAILABLE");
        try {
            AuditFault.failFailure=true;
            assertThat(call("DELETE","/api/organization/"+root,token,null).statusCode()).isEqualTo(403);
        } finally { AuditFault.failFailure=false; }
    }

    @Test
    void concurrentDuplicateOrganizationsYieldOneSuccessAndOneConflict() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String body="{\"parentId\":\""+root+"\",\"code\":\"CONCURRENT\",\"name\":\"Concurrent\",\"sort\":0}";
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var first=executor.submit(()->call("POST","/api/organization",token,body).statusCode());
            var second=executor.submit(()->call("POST","/api/organization",token,body).statusCode());
            assertThat(List.of(first.get(),second.get())).containsExactlyInAnyOrder(200,409);
        }
    }

    @Test
    void permissionsMergePerFunctionAndStrictDescendantsExcludeTheCurrentOrganization() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String parent=createOrganization(root,"MERGE","Merge parent");
        String child=createOrganization(parent,"MERGE_CHILD","Merge child");
        String own=createRole("MERGE_OWN","ORG",List.of("system:account:query","system:organization:query"));
        String all=createRole("MERGE_ALL","ALL",List.of("system:organization:query"));
        String account=createAccount("merge-account",parent);
        assertThat(assign(token,account,List.of(own,all),List.of()).statusCode()).isEqualTo(200);
        String access=access("merge-account","x");
        var profile=json.readTree(call("GET","/api/iam/permission-profile",access,null).body()).path("data");
        assertThat(profile.path("use").path("system:account:query").path("all").asBoolean()).isFalse();
        assertThat(profile.path("use").path("system:organization:query").path("all").asBoolean()).isTrue();
        assertThat(profile.has("grant")).isFalse();
        String strict=createRole("STRICT","SUB_ORG",List.of("system:organization:query"));
        assertThat(assign(token,account,List.of(strict),List.of(own,all)).statusCode()).isEqualTo(200);
        var tree=call("GET","/api/organization/tree",access,null);
        assertThat(tree.statusCode()).isEqualTo(200);
        assertThat(tree.body()).contains(child, parent,root);
        assertThat(scopes.resolve(UUID.fromString(account), "system:organization:query").organizationIds())
                .containsExactly(UUID.fromString(child));
    }

    @Test
    void organizationTreeAndRoleCandidatesAreGlobal() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String parent=createOrganization(root,"LOCAL_EDIT","Local");
        String actorRole=createRole("LOCAL_EDITOR","ORG",List.of("system:organization:query","system:organization:update",
                "system:account:query","system:account:assign-role"));
        String actor=createAccount("local-editor",parent);
        assertThat(assign(token,actor,List.of(actorRole),List.of()).statusCode()).isEqualTo(200);
        String access=access("local-editor","x");
        assertThat(call("GET","/api/organization/tree",access,null).body()).contains(parent, root);
        assertThat(call("PUT","/api/organization/"+parent,access,
                "{\"parentId\":null,\"code\":\"LOCAL_EDIT\",\"name\":\"Renamed locally\",\"sort\":0}").statusCode()).isEqualTo(200);
        assertThat(call("GET","/api/organization/tree",access,null).body()).contains("Renamed locally");
        String reader=createRole("LOCAL_READER","ORG",List.of("system:organization:query"));
        assertThat(call("GET","/api/role/options?organizationId="+parent,access,null).body()).contains(reader);
        assertThat(call("GET","/api/role/options?organizationSelected=true",access,null).body()).contains(reader);
    }

    @Test
    void roleStatusNeedsItsOwnActionButNotAllData() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String org=createOrganization(root,"STATUS_TEST","Status");
        String admin=createRole("STATUS_ADMIN","ALL",List.of("system:role:query","system:role:update"));
        String status=createRole("STATUS_SELF","SELF",List.of("system:role:status"));
        String actor=createAccount("status-admin",org);
        assertThat(assign(token,actor,List.of(admin),List.of()).statusCode()).isEqualTo(200);
        String target=createRole("STATUS_TARGET","ALL",List.of("system:organization:query"));
        String access=access("status-admin","x");
        assertThat(call("PUT","/api/role/"+target+"/status",access,"{\"enabled\":false}").statusCode()).isEqualTo(403);
        String changed=roleInput("STATUS_TARGET")
                .replace("\"enabled\":true","\"enabled\":false");
        assertThat(call("PUT","/api/role/"+target,access,changed).statusCode()).isEqualTo(403);
        assertThat(assign(token,actor,List.of(status),List.of()).statusCode()).isEqualTo(200);
        assertThat(call("PUT","/api/role/"+target,access,changed).statusCode()).isEqualTo(200);
    }

    @Test
    void relativeRangesFollowHierarchyAndTransfersWithoutChangingGlobalAccess() throws Exception {
        String root = accountPage(token, "/api/organization/tree").get(0).path("id").asString();
        String a = createOrganization(root, "MOVING_A", "A");
        String b = createOrganization(root, "MOVING_B", "B");
        String branch = createOrganization(a, "SWITCH_BRANCH", "Subteam");
        String detached = createAccount("no-relative-roles", null);
        String member = createAccount("relative-branch-reader", a);
        String access = access("relative-branch-reader", "x");
        String path = "/api/account/" + member;
        for (String scope : List.of("ORG", "SUB_ORG", "ORG_AND_SUB")) {
            String role = createRole("TREE_" + scope, scope, List.of("system:organization:query"));
            assertThat(assign(token, detached, List.of(role), List.of()).statusCode()).as(scope).isEqualTo(200);
            assertThat(assign(token, member, List.of(role), List.of()).statusCode()).isEqualTo(200);
            assertThat(scopes.resolve(UUID.fromString(detached), "system:organization:query").organizationIds()).isEmpty();
            if (!scope.equals("ORG_AND_SUB")) {
                assertThat(assign(token, member, List.of(), List.of(role)).statusCode()).isEqualTo(200);
            }
        }
        String tree = "/api/organization/tree";
        assertThat(accountPage(access, tree).toString()).contains(a, b, branch);
        UUID subject = UUID.fromString(member);
        assertThat(scopes.resolve(subject, "system:organization:query").organizationIds())
                .containsExactlyInAnyOrder(UUID.fromString(a), UUID.fromString(branch));
        String reparent = json.writeValueAsString(java.util.Map.of("parentId", b, "code", "SWITCH_BRANCH", "name", "Subteam", "sort", 0));
        assertThat(call("PUT", "/api/organization/" + branch, token, reparent).statusCode()).isEqualTo(200);
        assertThat(scopes.resolve(subject, "system:organization:query").organizationIds()).containsExactly(UUID.fromString(a));
        String move = json.writeValueAsString(java.util.Map.of("organizationId", b));
        assertThat(call("PUT", path + "/organization", token, move).statusCode()).isEqualTo(200);
        assertThat(scopes.resolve(subject, "system:organization:query").organizationIds())
                .containsExactlyInAnyOrder(UUID.fromString(b), UUID.fromString(branch));
        assertThat(accountPage(token, path + "/detail-card").at("/account/roleCodes")).isEqualTo(json.readTree("[\"TREE_ORG_AND_SUB\"]"));
    }

    @Test
    void assignmentRechecksTheActorsPermissionInsteadOfTrustingOldOptions() throws Exception {
        String authority = createRole("RACE_DELEGATOR", "ALL", List.of("system:account:assign-role", "system:account:query"));
        String officer = createAccount("race-delegator", null);
        String recipient = createAccount("race-recipient", null);
        assertThat(assign(token, officer, List.of(authority), List.of()).statusCode()).isEqualTo(200);
        String signedIn = access("race-delegator", "x");
        String role = createRole("CHANGING_RIGHTS", "ALL", List.of("system:organization:query"));
        assertThat(accountPage(signedIn, "/api/role/options?accountId=" + recipient).toString()).contains(role);
        String replacement = rights("ALL", List.of(permission("system:account:query")));
        assertWriteRejectedAfter("system:role:permission",
                () -> call("PUT", "/api/role/" + authority + "/permissions", token, replacement),
                () -> assign(signedIn, recipient, List.of(role), List.of()));
        assertThat(accountPage(signedIn, "/api/account/" + recipient + "/detail-card").at("/account/roles").size()).isZero();
    }

    @Test
    void aManagementWriteWaitingBehindRevocationMustRecheckTheNewPermissions() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String org=createOrganization(root,"RACE","Race");
        String role=createRole("RACE_CREATOR","ORG",List.of("system:organization:create"));
        String actor=createAccount("racing-creator",org);
        assertThat(assign(token,actor,List.of(role),List.of()).statusCode()).isEqualTo(200);
        String access=access("racing-creator","x");
        assertWriteRejectedAfter("system:role:status",
                () -> call("PUT", "/api/role/" + role + "/status", token, "{\"enabled\":false}"),
                () -> call("POST", "/api/organization", access,
                        "{\"parentId\":\"" + org + "\",\"code\":\"RACE_FORBIDDEN\",\"name\":\"Must not exist\",\"sort\":0}"));
        assertThat(call("GET","/api/organization/tree",token,null).body()).doesNotContain("RACE_FORBIDDEN");
    }

    private void assertWriteRejectedAfter(String action, java.util.concurrent.Callable<HttpResponse<String>> first,
                                          java.util.concurrent.Callable<HttpResponse<String>> second) throws Exception {
        AuditFault.heldAction = action;
        AuditFault.entered = new java.util.concurrent.CountDownLatch(1);
        AuditFault.release = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var change = executor.submit(first);
            assertThat(AuditFault.entered.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var waiting = executor.submit(second);
            try {
                // Observe contention only to synchronize the requests; assertions use their HTTP results.
                await().atMost(Duration.ofSeconds(5)).until(() -> database.sql("""
                        SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE wait_event_type='Lock'
                            AND query LIKE 'SELECT pg_advisory_xact_lock(%')
                        """).query(Boolean.class).single());
            } finally {
                AuditFault.release.countDown();
            }
            assertThat(change.get().statusCode()).isEqualTo(200);
            assertThat(waiting.get().statusCode()).isEqualTo(403);
        } finally {
            AuditFault.heldAction = null;
            AuditFault.release.countDown();
            AuditFault.entered = null;
            AuditFault.release = null;
        }
    }

    @Test
    void globalAccountListCanOptIntoAFunctionSpecificDataRange() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String org=createOrganization(root,"FIXED_EXAMPLE","Fixed example");
        String roleA=createRole("FIXED_A","ORG",List.of("system:account:query","system:file:query"));
        String roleB=createRole("FIXED_B","ALL",List.of("system:file:query"));
        String account=createAccount("fixed-example-account",org);
        assertThat(assign(token,account,List.of(roleA,roleB),List.of()).statusCode()).isEqualTo(200);
        String access=access("fixed-example-account","x");
        var profile=json.readTree(call("GET","/api/iam/permission-profile",access,null).body()).path("data").path("use");
        assertThat(profile.path("system:account:query").path("all").asBoolean()).isFalse();
        assertThat(profile.path("system:account:query").path("organizationIds").get(0).asString()).isEqualTo(org);
        assertThat(profile.path("system:file:query").path("all").asBoolean()).isTrue();
        assertThat(call("GET","/api/account/list?username=organization-owner",access,null).body()).contains("organization-owner");
        var actor = UUID.fromString(account);
        var range = scopes.resolve(actor, "system:account:query");
        var args = new java.util.HashMap<String,Object>();
        String predicate = range.predicate("a.id", "a.organization_id", args);
        assertThat(database.sql("SELECT username FROM freesia.sys_account a WHERE " + predicate)
                .params(args).query(String.class).list()).containsExactly("fixed-example-account");
        range.require(null, UUID.fromString(org));
        assertThatThrownBy(() -> range.require(actor, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> scopes.resolve(actor, "system:account:update"))
                .isInstanceOf(ApiException.class);
        assertThat(scopes.resolve(actor, "system:file:query").all()).isTrue();
    }

    @Test
    void permissionEditingAndAssignmentAreIndependentOfDataScope() throws Exception {
        String org=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String team=createOrganization(org,"SECOND_REVIEW","Review");
        String edit=createRole("ROLE_EDITOR","ALL",List.of("system:role:query","system:role:update","system:account:assign-role"));
        String narrow=createRole("NARROW_ROLE_EDIT","SELF",List.of("system:role:permission"));
        String actor=createAccount("role-editor",team);
        assertThat(assign(token,actor,List.of(edit,narrow),List.of()).statusCode()).isEqualTo(200);
        String target=createRole("ROLE_EDIT_TARGET","ALL",List.of("system:organization:query"));
        String access=access("role-editor","x");
        String payload=rights("ALL",
                List.of(permission("system:organization:query"),permission("system:organization:update")));
        assertThat(call("PUT","/api/role/"+target+"/permissions",access,payload).statusCode()).isEqualTo(200);
        assertThat(call("PUT","/api/role/"+target,access,payload).statusCode()).isEqualTo(400);

        String selfAssignment=createRole("SELF_ASSIGNMENT","SELF",List.of("system:account:query","system:account:assign-role"));
        String self=createAccount("self-assign-account",team);
        assertThat(assign(token,self,List.of(selfAssignment),List.of()).statusCode()).isEqualTo(200);
        String selfReader=createRole("ONLY_SELF_READER","SELF",List.of("system:organization:query"));
        String selfAccess=access("self-assign-account","x");
        assertThat(call("GET","/api/role/options?accountId="+self,selfAccess,null).body()).contains(selfReader);
        assertThat(assign(selfAccess,self,List.of(selfReader),List.of()).statusCode()).isEqualTo(200);
        assertThat(call("GET","/api/role/options?organizationId="+team,selfAccess,null).body()).contains(selfReader);
    }

    @Test
    void assigningGlobalDataDoesNotRequireTheFunctionOnTheAssigner() throws Exception {
        String root=json.readTree(call("GET","/api/organization/tree",token,null).body()).path("data").get(0).path("id").asString();
        String team=createOrganization(root,"CANDIDATE_PARITY","Candidate parity");
        String local=createRole("LOCAL_ASSIGN","ORG",List.of("system:account:assign-role"));
        String reader=createRole("ALL_FILE_READER","ALL",List.of("system:file:query"));
        String actor=createAccount("parity-actor",team);
        String target=createAccount("parity-target",team);
        assertThat(assign(token,actor,List.of(local),List.of()).statusCode()).isEqualTo(200);
        String access=access("parity-actor","x");
        var candidates=call("GET","/api/role/options?accountId="+target,access,null);
        assertThat(candidates.statusCode()).isEqualTo(200);
        assertThat(candidates.body()).contains(reader);
        assertThat(assign(access,target,List.of(reader),List.of()).statusCode()).isEqualTo(200);
        assertThat(scopes.resolve(UUID.fromString(target), "system:file:query").all()).isTrue();
    }

    @Test
    void accountSearchJoinsProfilesOnlyWhenNeededForMatchingOrDisplayingThePage() throws Exception {
        String id = createAccount("page-profile", null);
        String missing = createAccount("page-no-profile", null);
        database.sql("DELETE FROM freesia.sys_profile WHERE account_id=:id").param("id", UUID.fromString(missing)).update();
        database.sql("""
                INSERT INTO freesia.sys_profile(account_id,email) VALUES(:id,'Profile@example.org')
                ON CONFLICT(account_id) DO UPDATE SET email=excluded.email
                """).param("id", UUID.fromString(id)).update();
        database.sql("UPDATE freesia.sys_account SET remark='Operator' WHERE id=:id")
                .param("id", UUID.fromString(id)).update();
        String path = "/api/account/list?username=page-&size=1";
        assertThat(accountPage(token, path).path("total").asInt()).isEqualTo(2);
        var page = accountPage(token, path + "&email=PROFILE&remark=operator&status=1");
        assertThat(page.path("total").asInt()).isOne();
        assertThat(page.at("/records/0/accountId").asString()).isEqualTo(id);
        assertThat(page.at("/records/0/email").asString()).isEqualTo("Profile@example.org");
        var missingEmail = accountPage(token, path + "&email=missing");
        assertThat(missingEmail.path("total").asInt()).isZero();
        assertThat(missingEmail.path("records").size()).isZero();
        var beyond = accountPage(token, path + "&current=3");
        assertThat(beyond.path("total").asInt()).isEqualTo(2);
        assertThat(beyond.path("records").size()).isZero();
    }

    @Test
    void presenceFilterCountsOnlyVisibleMatchesBeforePagingAndFollowsTransfersAndRevocation(@Autowired JdbcClient jdbc) throws Exception {
        String root = json.readTree(call("GET", "/api/organization/tree", token, null).body()).path("data").get(0).path("id").asString();
        String team = createOrganization(root, "PRESENCE", "Presence");
        String other = createOrganization(root, "ELSEWHERE", "Elsewhere");
        String reader = createRole("PRESENCE_READ", "ORG", List.of("system:account:query"));
        String unrelated = createRole("PRESENCE_UNRELATED", "ALL", List.of("system:file:query"));
        String actor = createAccount("presence-reader", team);
        String oldest = createAccount("presence-first", team);
        // Separate the two active accounts by a full batch of never-signed-in accounts.
        jdbc.sql("""
                INSERT INTO freesia.sys_account(username,organization_id,password_hash)
                SELECT 'presence-batch-' || n, organization_id, password_hash
                FROM freesia.sys_account CROSS JOIN generate_series(1,128) n WHERE id=:id
                """).param("id", UUID.fromString(oldest)).update();
        String newest = createAccount("presence-last", team);
        createAccount("presence-idle", team);
        String remote = createAccount("presence-remote", other);
        for (String name : List.of("presence-first", "presence-last", "presence-remote")) {
            assertThat(call("POST", "/api/session/activity", access(name, "x"), null).statusCode()).isEqualTo(200);
        }
        assertThat(assign(token, actor, List.of(unrelated), List.of()).statusCode()).isEqualTo(200);
        String viewer = access("presence-reader", "x");
        String path = "/api/account/list?username=presence-&size=1&activeStatus=";
        assertThat(call("GET", path + "1", viewer, null).statusCode()).isEqualTo(403);
        assertThat(assign(token, actor, List.of(reader), List.of()).statusCode()).isEqualTo(200);
        var first = accountPage(viewer, path + "1");
        assertThat(first.path("total").asLong()).isEqualTo(3);
        assertThat(first.at("/records/0/accountId").asString()).isEqualTo(remote);
        var second = accountPage(viewer, path + "1&current=2");
        assertThat(second.path("total").asLong()).isEqualTo(3);
        assertThat(second.at("/records/0/accountId").asString()).isEqualTo(newest);
        assertThat(accountPage(viewer, path + "1&current=4").path("records").size()).isZero();
        assertThat(accountPage(viewer, path + "1&current=3").at("/records/0/accountId").asString()).isEqualTo(oldest);
        var offline = accountPage(viewer, "/api/account/list?username=presence-&activeStatus=2&size=100&current=2");
        assertThat(offline.path("total").asLong()).isEqualTo(130);
        assertThat(offline.path("records").size()).isEqualTo(30);
        assertThat(accountPage(viewer, path).path("total").asLong()).isEqualTo(133);
        assertThat(accountPage(viewer, path + "3").path("total").asLong()).isZero();
        assertThat(call("GET", path + "4", viewer, null).statusCode()).isEqualTo(400);
        String details = "/api/account/" + newest + "/detail-card";
        var card = json.readTree(call("GET", details, viewer, null).body()).path("data");
        assertThat(card.path("header").path("activeStatus").asString()).isEqualTo("1");
        assertThat(card.path("account").path("activeStatus").asString()).isEqualTo("1");
        assertThat(call("PUT", "/api/account/" + newest + "/organization", token,
                "{\"organizationId\":\"" + other + "\"}").statusCode()).isEqualTo(200);
        assertThat(call("GET", details, viewer, null).statusCode()).isEqualTo(200);
        assertThat(accountPage(viewer, path + "1").path("total").asLong()).isEqualTo(3);
        for (String status : List.of("2", "1")) {
            assertThat(call("PUT", "/api/account/" + oldest + "/status", token,
                    "{\"status\":\"" + status + "\"}").statusCode()).isEqualTo(200);
            assertThat(accountPage(viewer, path + "1").path("total").asLong()).isEqualTo(2);
        }
    }

    private JsonNode accountPage(String viewer, String path) throws Exception {
        var result = call("GET", path, viewer, null);
        assertThat(result.statusCode()).isEqualTo(200);
        return json.readTree(result.body()).path("data");
    }

    @Test
    void accountTimeFiltersBindUtcInstantsAndExcludeFutureRecordsWithoutReturningServerErrors() throws Exception {
        assertThat(call("GET","/api/account/list?createTimeStart=2099-01-01T00:00:00Z",token,null).statusCode()).isEqualTo(200);
        var result=json.readTree(call("GET","/api/account/list?updateTimeStart=2099-01-01T00:00:00Z",token,null).body()).path("data");
        assertThat(result.path("total").asLong()).isZero();
        assertThat(result.path("records").size()).isZero();
        var past=call("GET","/api/account/list?username=organization-owner&createTimeStart=2000-01-01T00:00:00Z&createTimeEnd=2099-01-01T00:00:00Z",token,null);
        assertThat(past.statusCode()).isEqualTo(200);
        assertThat(past.body()).contains("organization-owner");
    }

    String createOrganization(String parent, String code, String name) throws Exception {
        var result=call("POST","/api/organization",token,"{\"parentId\":\""+parent+"\",\"code\":\""+code+"\",\"name\":\""+name+"\",\"sort\":0}");
        assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
        return json.readTree(result.body()).path("data").asString();
    }
    String permission(String code) throws Exception {
        for(JsonNode node:json.readTree(call("GET","/api/role/permission-options",token,null).body()).path("data")) {
            if(code.equals(node.path("authMark").asString()))return node.path("id").asString();
        }
        throw new IllegalArgumentException("Missing permission "+code);
    }
    String roleInput(String code) {
        return json.writeValueAsString(java.util.Map.of("roleCode", code, "roleName", code, "description", "", "enabled", true));
    }
    String rights(String scope, List<String> menus) {
        return json.writeValueAsString(java.util.Map.of("dataScope", scope, "customOrganizationIds", List.of(), "menuIds", menus));
    }
    String configuredRole(String code, String scope, List<String> organizations, List<String> menuIds) throws Exception {
        return com.freesia.system.RoleHttpFixture.configuredRole((method, path, body) -> {
            var result = call(method, path, token, json.writeValueAsString(body));
            assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
            return json.readTree(result.body()).path("data");
        }, code, code, scope, organizations, menuIds);
    }
    String createRole(String code,String scope,List<String> menus) throws Exception {
        var use=new java.util.ArrayList<String>();for(String p:menus)use.add(permission(p));
        return configuredRole(code, scope, List.of(), use);
    }
    String createAccount(String name,String organization) throws Exception {
        var result=call("POST","/api/account",token,"{\"username\":\""+name+"\",\"password\":\"x\",\"roleIds\":[],\"organizationId\":"
                +(organization==null?"null":"\""+organization+"\"")+"}");
        assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
        return json.readTree(result.body()).path("data").asString();
    }
    String access(String name,String password) throws Exception {
        var result=call("POST","/api/auth/login",null,json.writeValueAsString(java.util.Map.of("userName",name,"password",password)));
        assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
        return json.readTree(result.body()).path("data").path("token").asString();
    }
    HttpResponse<String> assign(String actor,String target,List<String> add,List<String> remove) throws Exception {
        return call("PUT","/api/account/"+target+"/roles",actor,
                json.writeValueAsString(java.util.Map.of("addRoleIds",add,"removeRoleIds",remove)));
    }

    HttpResponse<String> call(String method, String path, String access, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20)).header("Accept-Language", "en").header("X-Freesia-CSRF", "1")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (access != null) request.header("Authorization", access);
        if (body != null) request.header("Content-Type", "application/json");
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
