-- 未正式发布的开发基线：每种语言只维护一份 V1，不按开发步骤新增迁移版本。
-- 仅用于空库初始化；中文/英文脚本通过 FREESIA_DB_LANGUAGE=zh/en 二选一，禁止同时执行。
-- 已初始化数据库不能靠切换脚本翻译数据；不导入旧业务数据，不种子账号或凭据。
CREATE SCHEMA IF NOT EXISTS freesia;
COMMENT ON SCHEMA freesia IS 'Freesia 业务表所在 schema；Flyway 历史表固定保存在 public。';

-- 身份与访问管理：账号、资料、角色、菜单及认证策略均由 IAM 拥有。
-- 账号与密码凭据；不预置管理员，bootstrap-admin 显式创建首位超管，默认用户名为 Freesia。
-- 组织不设启停状态，仅承载树和数据范围。
CREATE TABLE freesia.sys_organization (
    id uuid DEFAULT uuidv7() PRIMARY KEY,
    parent_id uuid REFERENCES freesia.sys_organization(id),
    code varchar(80) NOT NULL UNIQUE,
    name varchar(100) NOT NULL,
    remark varchar(500),
    sort integer NOT NULL DEFAULT 0,
    is_root boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (id IS DISTINCT FROM parent_id),
    CHECK (length(btrim(code)) BETWEEN 1 AND 80 AND length(btrim(name)) BETWEEN 1 AND 100),
    CHECK (is_root = (parent_id IS NULL)),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_organization.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_organization.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_organization IS '组织树与数据权限承载；不设启停状态，根仅供初始化超管使用。';
COMMENT ON COLUMN freesia.sys_organization.id IS '组织主键，由 PostgreSQL uuidv7() 生成。';
COMMENT ON COLUMN freesia.sys_organization.parent_id IS '父组织；仅唯一根为空，禁止自身引用及循环。';
COMMENT ON COLUMN freesia.sys_organization.code IS '稳定唯一编码，根固定 ROOT。';
COMMENT ON COLUMN freesia.sys_organization.name IS '组织显示名称。';
COMMENT ON COLUMN freesia.sys_organization.remark IS '可空备注，最多 500 字符。';
COMMENT ON COLUMN freesia.sys_organization.sort IS '同级顺序，相同顺序按 UUID 排序。';
COMMENT ON COLUMN freesia.sys_organization.is_root IS '唯一超管专属根标记，不是状态。';
COMMENT ON COLUMN freesia.sys_organization.created_at IS '创建时间，带时区。';
COMMENT ON COLUMN freesia.sys_organization.updated_at IS '最近更新时间，由写用例维护。';
CREATE UNIQUE INDEX uk_organization_root ON freesia.sys_organization(is_root) WHERE is_root;
COMMENT ON INDEX freesia.uk_organization_root IS '只允许一个专属根。';
INSERT INTO freesia.sys_organization(code,name,is_root) VALUES ('ROOT','系统组织',true);

CREATE TABLE freesia.sys_account (
    id uuid DEFAULT uuidv7() PRIMARY KEY,
    username varchar(50) NOT NULL,
    organization_id uuid REFERENCES freesia.sys_organization(id),
    remark varchar(500),
    password_hash text NOT NULL,
    password_changed_at timestamptz,
    enabled boolean NOT NULL DEFAULT true,
    abnormal boolean NOT NULL DEFAULT false CHECK (NOT abnormal OR enabled),
    deleted boolean NOT NULL DEFAULT false,
    session_version bigint NOT NULL DEFAULT 0 CHECK (session_version >= 0),
    deleted_at timestamptz,
    must_change_password boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (username = btrim(username) AND length(username) BETWEEN 3 AND 50),
    CHECK (password_hash LIKE '$argon2id$%'),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_account.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_account.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_account IS '账号与密码凭据；不预置管理员，bootstrap-admin 显式创建首位超管，默认用户名为 Freesia。';
COMMENT ON COLUMN freesia.sys_account.id IS '账号主键，由 PostgreSQL uuidv7() 生成。';
COMMENT ON COLUMN freesia.sys_account.username IS '登录名，必须无首尾空白且为 3–50 字符；未删除账号内唯一。';
COMMENT ON COLUMN freesia.sys_account.organization_id IS '可空单一所属组织，根仅供唯一超管。';
COMMENT ON COLUMN freesia.sys_account.remark IS '可空账号备注，最多 500 字符。';
COMMENT ON COLUMN freesia.sys_account.password_hash IS 'Argon2id PHC 密码摘要，包含计算参数；禁止存储明文密码。';
COMMENT ON COLUMN freesia.sys_account.password_changed_at IS '最近一次实际改密或管理员重置时刻；历史未知为空，不由资料更新时间推断。';
COMMENT ON COLUMN freesia.sys_account.enabled IS '账号是否启用；禁用后拒绝登录和鉴权。';
COMMENT ON COLUMN freesia.sys_account.abnormal IS '人工异常状态标记；不阻断登录，停用时清除；不包含自动判定规则。';
COMMENT ON COLUMN freesia.sys_account.deleted IS '逻辑删除标记；登录、授权及用户名唯一性检查排除已删除账号。';
COMMENT ON COLUMN freesia.sys_account.session_version IS '账号会话撤销代际；停用、删除或重置密码递增，重新启用不重置，旧会话版本不可恢复。';
COMMENT ON COLUMN freesia.sys_account.deleted_at IS '逻辑删除时间，可空；由删除用例维护。';
COMMENT ON COLUMN freesia.sys_account.must_change_password IS '是否要求修改密码的状态标记；实际流程由认证用例处理。';
COMMENT ON COLUMN freesia.sys_account.created_at IS '账号创建时间，带时区；默认当前事务时间。';
COMMENT ON COLUMN freesia.sys_account.updated_at IS '账号最近更新时间，带时区；后续更新由写入用例维护，不是自动触发器。';
CREATE UNIQUE INDEX uk_account_username_active ON freesia.sys_account (username) WHERE NOT deleted;
COMMENT ON INDEX freesia.uk_account_username_active IS '仅对未删除账号保证登录名唯一；允许删除后重新使用名称。';

-- 账号一对一个人资料；与登录凭据分离，语言用于账号偏好。
CREATE TABLE freesia.sys_profile (
    account_id uuid PRIMARY KEY REFERENCES freesia.sys_account(id),
    nickname varchar(100),
    email varchar(254),
    phone varchar(32),
    language varchar(8) NOT NULL DEFAULT 'zh' CHECK (language IN ('zh', 'en')),
    time_zone varchar(80),
    real_name varchar(50),
    gender integer CHECK (gender BETWEEN 0 AND 3),
    address varchar(255),
    introduction varchar(1000),
    signature varchar(255),
    position varchar(50),
    company varchar(100),
    tags jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(tags)='array' AND jsonb_array_length(tags)<=10),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_profile.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_profile.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON COLUMN freesia.sys_profile.real_name IS '可空真实姓名。';
COMMENT ON COLUMN freesia.sys_profile.gender IS '可空性别：0 未知、1 男、2 女、3 其他。';
COMMENT ON COLUMN freesia.sys_profile.address IS '可空联系地址。';
COMMENT ON COLUMN freesia.sys_profile.introduction IS '可空个人简介。';
COMMENT ON COLUMN freesia.sys_profile.signature IS '可空个性签名。';
COMMENT ON COLUMN freesia.sys_profile.position IS '可空职位。';
COMMENT ON COLUMN freesia.sys_profile.company IS '可空公司名称。';
COMMENT ON COLUMN freesia.sys_profile.tags IS '个人标签数组，最多十项；无标签为空数组。';
COMMENT ON TABLE freesia.sys_profile IS '账号一对一个人资料；与登录凭据分离，语言用于账号偏好。';
COMMENT ON COLUMN freesia.sys_profile.account_id IS '所属账号主键，同时为资料主键及 sys_account 外键。';
COMMENT ON COLUMN freesia.sys_profile.nickname IS '可空的用户昵称，保留用户原文。';
COMMENT ON COLUMN freesia.sys_profile.email IS '可空的个人资料联系邮箱，不代表已验证的安全邮箱。';
COMMENT ON COLUMN freesia.sys_profile.phone IS '可空的个人资料联系电话。';
COMMENT ON COLUMN freesia.sys_profile.language IS '账号偏好语言，仅 zh/en；默认与所选初始化脚本一致，不改变 HTTP 语言协商。';
COMMENT ON COLUMN freesia.sys_profile.time_zone IS '可空的账号显示时区；不改变数据库和 API 的 UTC 时间契约。';

-- 角色定义；只有一个内置超管，无等级或所属组织，数据范围仅用于主动接入的功能。

CREATE TABLE freesia.sys_account_security (
    account_id uuid PRIMARY KEY REFERENCES freesia.sys_account(id),
    security_email varchar(254) UNIQUE,
    email_verified_at timestamptz,
    email_login_verified_at timestamptz,
    email_mfa boolean NOT NULL DEFAULT false,
    binding_id uuid UNIQUE,
    totp_cipher text,
    key_version varchar(80),
    security_version bigint NOT NULL DEFAULT 0 CHECK (security_version >= 0),
    CHECK (email_verified_at IS NULL OR security_email IS NOT NULL),
    CHECK ((email_login_verified_at IS NULL) = (email_verified_at IS NULL)),
    CHECK (NOT email_mfa OR email_verified_at IS NOT NULL),
    CHECK ((binding_id IS NULL AND totp_cipher IS NULL AND key_version IS NULL)
        OR (binding_id IS NOT NULL AND totp_cipher IS NOT NULL AND key_version IS NOT NULL)),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_account_security.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_account_security.creator_id IS '创建人账号 ID；系统创建时为空。';
CREATE TABLE freesia.sys_totp_recovery_code (
    account_id uuid NOT NULL REFERENCES freesia.sys_account(id),
    binding_id uuid NOT NULL,
    code_digest char(64) NOT NULL,
    used_at timestamptz,
    PRIMARY KEY (binding_id, code_digest),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_totp_recovery_code.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_totp_recovery_code.creator_id IS '创建人账号 ID；系统创建时为空。';
CREATE TABLE freesia.sys_totp_used_step (
    binding_id uuid NOT NULL,
    time_step bigint NOT NULL CHECK (time_step >= 0),
    PRIMARY KEY (binding_id,time_step),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_totp_used_step.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_totp_used_step.creator_id IS '创建人账号 ID；系统创建时为空。';
CREATE TABLE freesia.sys_security_recovery_audit (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    actor_id uuid NOT NULL REFERENCES freesia.sys_account(id),
    target_id uuid NOT NULL REFERENCES freesia.sys_account(id),
    action varchar(64) NOT NULL CHECK (action IN ('system:account:reset-totp','system:account:disable-email-mfa')),
    reason varchar(1000) NOT NULL CHECK (length(trim(reason)) > 0),
    identity_verified boolean NOT NULL CHECK (identity_verified),
    created_at timestamptz NOT NULL DEFAULT now(),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_security_recovery_audit.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_security_recovery_audit.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_account_security IS '账号安全身份与因素；与资料联系邮箱独立。';
COMMENT ON COLUMN freesia.sys_account_security.account_id IS '账号主键与安全状态所有者。';
COMMENT ON COLUMN freesia.sys_account_security.security_email IS '安全邮箱，规范化后全局唯一；空表示未绑定，有地址未验证时仅可配合密码登录。';
COMMENT ON COLUMN freesia.sys_account_security.email_verified_at IS '安全邮箱激活时间，UTC；未绑定或待激活为空。';
COMMENT ON COLUMN freesia.sys_account_security.email_login_verified_at IS '个人中心额外登录资格验证时间，UTC；空表示无资格。';
COMMENT ON COLUMN freesia.sys_account_security.email_mfa IS '邮箱二次验证因素开关，默认关闭；只能对已验证安全邮箱开启。';
COMMENT ON COLUMN freesia.sys_account_security.binding_id IS '当前 TOTP 绑定代际 UUID；空表示未开启，每次绑定由数据库生成新值。';
COMMENT ON COLUMN freesia.sys_account_security.totp_cipher IS '带账号、用途及版本认证上下文的 AES-GCM 加密秘密；空表示未开启。';
COMMENT ON COLUMN freesia.sys_account_security.key_version IS 'TOTP 部署密钥版本，非秘密；空表示未开启。';
COMMENT ON COLUMN freesia.sys_account_security.security_version IS '安全状态代际，默认零；改变后旧在途证明失效。';
COMMENT ON TABLE freesia.sys_totp_recovery_code IS '当前绑定的单次恢复码摘要；原文仅生成响应可见。';
COMMENT ON COLUMN freesia.sys_totp_recovery_code.account_id IS '恢复码所属账号。';
COMMENT ON COLUMN freesia.sys_totp_recovery_code.binding_id IS '恢复码绑定代际；旧绑定不能验证。';
COMMENT ON COLUMN freesia.sys_totp_recovery_code.code_digest IS '恢复码 SHA-256 摘要，不保存原文。';
COMMENT ON COLUMN freesia.sys_totp_recovery_code.used_at IS 'UTC 成功消费时间；空表示尚未消费。';
COMMENT ON TABLE freesia.sys_totp_used_step IS '成功使用过的绑定与 TOTP 时间步，跨用途禁止重复成功。';
COMMENT ON COLUMN freesia.sys_totp_used_step.binding_id IS '已消费的绑定 UUID；保留已替换绑定记录不授予有效性。';
COMMENT ON COLUMN freesia.sys_totp_used_step.time_step IS 'Unix 时间除以 30 秒的非负时间步。';
COMMENT ON TABLE freesia.sys_security_recovery_audit IS '管理员恢复安全因素时保存的身份核实声明，与成功业务审计同事务。';
COMMENT ON COLUMN freesia.sys_security_recovery_audit.id IS '数据库生成的 UUIDv7 声明主键。';
COMMENT ON COLUMN freesia.sys_security_recovery_audit.actor_id IS '声明已核实本人身份的操作者。';
COMMENT ON COLUMN freesia.sys_security_recovery_audit.target_id IS '被恢复的目标账号。';
COMMENT ON COLUMN freesia.sys_security_recovery_audit.action IS '独立授权的 TOTP 重置或关闭邮箱二次验证动作。';
COMMENT ON COLUMN freesia.sys_security_recovery_audit.reason IS '管理员填写的恢复原因，非空，最多 1000 字符。';
COMMENT ON COLUMN freesia.sys_security_recovery_audit.identity_verified IS '显式身份核实声明，成功记录只能为真。';
COMMENT ON COLUMN freesia.sys_security_recovery_audit.created_at IS '声明保存时间，UTC，默认当前事务时间。';

CREATE TABLE freesia.sys_role (
    id uuid DEFAULT uuidv7() PRIMARY KEY,
    role_code varchar(80) NOT NULL,
    role_name varchar(100) NOT NULL,
    built_in boolean NOT NULL DEFAULT false,
    description varchar(500) NOT NULL DEFAULT '',
    data_scope varchar(24) NOT NULL DEFAULT 'SELF' CHECK (data_scope IN ('SELF','SUB_ORG','ORG','ORG_AND_SUB','CUSTOM_ORGS','ALL')),
    enabled boolean NOT NULL DEFAULT true,
    deleted boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_role.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_role.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_role IS '角色定义；只有一个内置超管，无等级或所属组织，数据范围仅用于主动接入的功能。';
COMMENT ON COLUMN freesia.sys_role.id IS '角色主键，由 PostgreSQL uuidv7() 生成。';
COMMENT ON COLUMN freesia.sys_role.role_code IS '稳定角色编码；仅内置 R_SUPER，不随语言改变。';
COMMENT ON COLUMN freesia.sys_role.role_name IS '角色显示名称；内置种子文案随初始化语言选择，业务自定义名称保留原文。';
COMMENT ON COLUMN freesia.sys_role.built_in IS '是否为产品内置角色。';
COMMENT ON COLUMN freesia.sys_role.description IS '角色说明，最多 500 字符。';
COMMENT ON COLUMN freesia.sys_role.data_scope IS '角色统一数据范围；相对组织按实际持有者解释。';
COMMENT ON COLUMN freesia.sys_role.enabled IS '角色是否启用；禁用角色不参与授权。';
COMMENT ON COLUMN freesia.sys_role.deleted IS '逻辑删除标记；已删除角色不参与授权和有效编码唯一性。';
COMMENT ON COLUMN freesia.sys_role.created_at IS '角色创建时间，带时区；默认当前事务时间。';
COMMENT ON COLUMN freesia.sys_role.updated_at IS '角色最近更新时间，带时区；后续更新由写入用例维护。';
CREATE UNIQUE INDEX uk_role_code_active ON freesia.sys_role(role_code) WHERE NOT deleted;
COMMENT ON INDEX freesia.uk_role_code_active IS '仅对未删除角色保证稳定编码唯一。';
-- 唯一内置角色，明确授予所有菜单及按钮权限。
INSERT INTO freesia.sys_role(role_code, role_name, built_in, data_scope) VALUES ('R_SUPER','超级管理员',true,'ALL');

-- 账号与角色关联；复合主键防止同一角色重复分配。
CREATE TABLE freesia.sys_account_role (
    account_id uuid NOT NULL REFERENCES freesia.sys_account(id),
    role_id uuid NOT NULL REFERENCES freesia.sys_role(id),
    PRIMARY KEY (account_id, role_id),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_account_role.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_account_role.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_account_role IS '账号与角色关联；复合主键防止同一角色重复分配。';
COMMENT ON COLUMN freesia.sys_account_role.account_id IS '账号主键，引用 sys_account。';
COMMENT ON COLUMN freesia.sys_account_role.role_id IS '角色主键，引用 sys_role。';

-- 菜单与按钮权限定义；菜单隐藏只控制展示，不能代替后端鉴权。
CREATE TABLE freesia.sys_menu (
    id uuid DEFAULT uuidv7() PRIMARY KEY,
    parent_id uuid REFERENCES freesia.sys_menu(id),
    name varchar(100) NOT NULL,
    menu_type varchar(8) NOT NULL CHECK (menu_type IN ('menu', 'button')),
    title varchar(120) NOT NULL,
    title_i18n jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(title_i18n) = 'object'),
    path varchar(255),
    component varchar(255),
    redirect varchar(255),
    icon varchar(100),
    auth_mark varchar(120),
    sort integer NOT NULL DEFAULT 0,
    enabled boolean NOT NULL DEFAULT true,
    deleted boolean NOT NULL DEFAULT false,
    keep_alive boolean NOT NULL DEFAULT false,
    is_hide boolean NOT NULL DEFAULT false,
    is_hide_tab boolean NOT NULL DEFAULT false,
    link varchar(2048),
    is_iframe boolean NOT NULL DEFAULT false,
    show_badge boolean NOT NULL DEFAULT false,
    show_text_badge varchar(80),
    fixed_tab boolean NOT NULL DEFAULT false,
    active_path varchar(255),
    is_full_page boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (id IS DISTINCT FROM parent_id),
    CHECK (auth_mark IS NULL OR length(btrim(auth_mark)) > 0),
    CHECK (NOT is_iframe OR link IS NOT NULL),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_menu.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_menu.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_menu IS '菜单与按钮权限定义；菜单隐藏只控制展示，不能代替后端鉴权。';
COMMENT ON COLUMN freesia.sys_menu.id IS '菜单或按钮主键，由 PostgreSQL uuidv7() 生成。';
COMMENT ON COLUMN freesia.sys_menu.parent_id IS '父菜单主键；空值表示根节点，不能引用自身。';
COMMENT ON COLUMN freesia.sys_menu.name IS '稳定前端路由/节点名称，未删除节点内唯一；不是本地化显示标题。';
COMMENT ON COLUMN freesia.sys_menu.menu_type IS '节点类型：menu 为菜单，button 为按钮权限。';
COMMENT ON COLUMN freesia.sys_menu.title IS '目录、菜单或按钮的必填默认名称，缺少对应语言名称时显示。';
COMMENT ON COLUMN freesia.sys_menu.title_i18n IS '按语言维护的可选名称；空对象表示所有语言使用默认名称。';
COMMENT ON COLUMN freesia.sys_menu.path IS '可空的前端路由路径；子路由可使用相对路径。';
COMMENT ON COLUMN freesia.sys_menu.component IS '可空的前端组件定位符，必须与现有路由组件约定一致。';
COMMENT ON COLUMN freesia.sys_menu.redirect IS '可空的前端路由重定向目标。';
COMMENT ON COLUMN freesia.sys_menu.icon IS '可空的前端图标标识。';
COMMENT ON COLUMN freesia.sys_menu.auth_mark IS '可空的稳定权限码；非空时不得为空白，未删除节点内唯一，供后端授权使用。';
COMMENT ON COLUMN freesia.sys_menu.sort IS '排序值；查询按此值及 UUID 排序，数值越小越靠前。';
COMMENT ON COLUMN freesia.sys_menu.enabled IS '节点是否启用；禁用节点不参与导航和授权。';
COMMENT ON COLUMN freesia.sys_menu.deleted IS '逻辑删除标记；已删除节点不参与导航和授权。';
COMMENT ON COLUMN freesia.sys_menu.keep_alive IS '前端页面组件是否缓存。';
COMMENT ON COLUMN freesia.sys_menu.is_hide IS '是否在菜单中隐藏；不影响后端鉴权要求。';
COMMENT ON COLUMN freesia.sys_menu.is_hide_tab IS '是否在前端标签栏中隐藏。';
COMMENT ON COLUMN freesia.sys_menu.link IS '可空的外部链接；内嵌页面必须提供。';
COMMENT ON COLUMN freesia.sys_menu.is_iframe IS '是否以内嵌 iframe 展示链接；启用时 link 不能为空。';
COMMENT ON COLUMN freesia.sys_menu.show_badge IS '是否显示菜单徽标。';
COMMENT ON COLUMN freesia.sys_menu.show_text_badge IS '可空的菜单文本徽标内容。';
COMMENT ON COLUMN freesia.sys_menu.fixed_tab IS '是否固定前端标签。';
COMMENT ON COLUMN freesia.sys_menu.active_path IS '可空的关联高亮菜单路径。';
COMMENT ON COLUMN freesia.sys_menu.is_full_page IS '是否以全屏页面展示。';
COMMENT ON COLUMN freesia.sys_menu.created_at IS '节点创建时间，带时区；默认当前事务时间。';
COMMENT ON COLUMN freesia.sys_menu.updated_at IS '节点最近更新时间，带时区；后续更新由写入用例维护。';
CREATE UNIQUE INDEX uk_menu_name_active ON freesia.sys_menu(name) WHERE NOT deleted;
COMMENT ON INDEX freesia.uk_menu_name_active IS '仅对未删除节点保证路由/节点名称唯一。';
CREATE UNIQUE INDEX uk_menu_auth_active ON freesia.sys_menu(auth_mark) WHERE NOT deleted AND auth_mark IS NOT NULL;
COMMENT ON INDEX freesia.uk_menu_auth_active IS '仅对未删除且配置权限码的节点保证权限码唯一。';

-- 角色与菜单/按钮授权关联；授权结果始终结合账号、角色及节点状态判断。
CREATE TABLE freesia.sys_role_menu_permission (
    role_id uuid NOT NULL REFERENCES freesia.sys_role(id),
    menu_id uuid NOT NULL REFERENCES freesia.sys_menu(id),
    PRIMARY KEY (role_id, menu_id),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_role_menu_permission.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_role_menu_permission.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_role_menu_permission IS '角色与菜单/按钮授权关联；授权结果始终结合账号、角色及节点状态判断。';
COMMENT ON COLUMN freesia.sys_role_menu_permission.role_id IS '被授予权限的角色主键，引用 sys_role。';
COMMENT ON COLUMN freesia.sys_role_menu_permission.menu_id IS '被授予的菜单或按钮主键，引用 sys_menu。';

CREATE TABLE freesia.sys_role_scope_organization (
    role_id uuid NOT NULL REFERENCES freesia.sys_role(id),
    organization_id uuid NOT NULL REFERENCES freesia.sys_organization(id),
    PRIMARY KEY (role_id,organization_id),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_role_scope_organization.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_role_scope_organization.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_role_scope_organization IS '指定组织范围明确勾选的节点，不自动包含未来子节点。';
COMMENT ON COLUMN freesia.sys_role_scope_organization.role_id IS '角色主键。';
COMMENT ON COLUMN freesia.sys_role_scope_organization.organization_id IS '明确选中的组织主键。';

-- 全局认证与会话策略；当前仅支持一条 global 配置。
CREATE TABLE freesia.sys_access_control (
    id uuid DEFAULT uuidv7() PRIMARY KEY,
    scope_key varchar(16) NOT NULL UNIQUE CHECK (scope_key = 'global'),
    password_login_enabled boolean NOT NULL DEFAULT true,
    email_login_enabled boolean NOT NULL DEFAULT true,
    password_generation bigint NOT NULL DEFAULT 0 CHECK (password_generation>=0),
    email_generation bigint NOT NULL DEFAULT 0 CHECK (email_generation>=0),
    forgot_password_enabled boolean NOT NULL DEFAULT true,
    recovery_generation bigint NOT NULL DEFAULT 0 CHECK (recovery_generation >= 0),
    access_seconds integer NOT NULL DEFAULT 1800 CHECK (access_seconds > 0),
    refresh_seconds integer NOT NULL DEFAULT 1209600 CHECK (refresh_seconds >= access_seconds),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_access_control.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_access_control.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_access_control IS '全局认证与会话策略；当前仅支持一条 global 配置。';
COMMENT ON COLUMN freesia.sys_access_control.id IS '策略主键，由 PostgreSQL uuidv7() 生成。';
COMMENT ON COLUMN freesia.sys_access_control.scope_key IS '策略范围固定为 global，唯一约束保证只有一条全局配置。';
COMMENT ON COLUMN freesia.sys_access_control.password_login_enabled IS '普通账号密码登录。';
COMMENT ON COLUMN freesia.sys_access_control.email_login_enabled IS '邮箱验证码直接登录。';
COMMENT ON COLUMN freesia.sys_access_control.password_generation IS '关闭密码登录时递增，使旧验证挑战失效。';
COMMENT ON COLUMN freesia.sys_access_control.email_generation IS '关闭邮箱登录时递增，使旧验证码失效。';
COMMENT ON COLUMN freesia.sys_access_control.forgot_password_enabled IS '全局密码找回开关；仅在邮件可用时开放。';
COMMENT ON COLUMN freesia.sys_access_control.recovery_generation IS '关闭时递增，重新开启后旧找回码仍无效。';
COMMENT ON COLUMN freesia.sys_access_control.access_seconds IS 'Access 凭据有效秒数，必须大于 0；默认 1800 秒（30 分钟）。';
COMMENT ON COLUMN freesia.sys_access_control.refresh_seconds IS '自登录开始的会话绝对期限秒数，至少等于 Access 有效期；默认 1209600 秒（14 天）。';
-- 初始化一条全局策略：Access 30 分钟，会话绝对期限 14 天。
INSERT INTO freesia.sys_access_control(scope_key) VALUES ('global');

-- 按认证场景保存验证失败阈值；原子计数与暂停状态存于 Valkey。
CREATE TABLE freesia.sys_verification_policy (
    scene varchar(32) PRIMARY KEY CHECK (scene IN ('password', 'login-mfa', 'email-code')),
    max_failures integer NOT NULL DEFAULT 5 CHECK (max_failures BETWEEN 1 AND 100),
    window_seconds integer NOT NULL DEFAULT 900 CHECK (window_seconds BETWEEN 1 AND 86400),
    pause_seconds integer NOT NULL DEFAULT 900 CHECK (pause_seconds BETWEEN 1 AND 86400),
    version bigint NOT NULL DEFAULT 0 CHECK (version>=0),
    changes jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(changes)='array'),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_verification_policy.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_verification_policy.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON COLUMN freesia.sys_verification_policy.version IS '规则版本，每次成功保存递增，防止在途旧判定覆盖。';
COMMENT ON COLUMN freesia.sys_verification_policy.changes IS '最近两天的规则变更时刻及参数，用于重算仍有效的失败事实；自然到期记录不复活。';
COMMENT ON TABLE freesia.sys_verification_policy IS '按认证场景保存验证失败阈值；原子计数与暂停状态存于 Valkey。';
COMMENT ON COLUMN freesia.sys_verification_policy.scene IS '认证场景主键：password 为密码，login-mfa 为二次验证，email-code 为各用途邮箱码。';
COMMENT ON COLUMN freesia.sys_verification_policy.max_failures IS '同一账号与来源 IP 在窗口内允许的失败阈值，1–100；默认 5 次。';
COMMENT ON COLUMN freesia.sys_verification_policy.window_seconds IS '失败计数窗口秒数，1–86400；默认 900 秒（15 分钟）。';
COMMENT ON COLUMN freesia.sys_verification_policy.pause_seconds IS '达到阈值后的暂停秒数，1–86400；默认 900 秒（15 分钟）。';
-- 密码与二次验证默认 5 次／15 分钟／暂停 15 分钟；邮箱码 5 分钟有效、重发间隔 60 秒。
INSERT INTO freesia.sys_verification_policy(scene) VALUES ('password'), ('login-mfa');
INSERT INTO freesia.sys_verification_policy(scene,window_seconds,pause_seconds) VALUES ('email-code',300,60);

-- 首位超管的一次性初始化标记；命令通过行锁保证并发执行只能完成一次。

CREATE TABLE freesia.sys_login_ip_policy (
    scope_key varchar(20) PRIMARY KEY CHECK (scope_key='global'),
    max_requests integer CHECK (max_requests>0),
    window_seconds integer NOT NULL DEFAULT 60 CHECK (window_seconds BETWEEN 1 AND 86400),
    version bigint NOT NULL DEFAULT 0 CHECK (version>=0),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_login_ip_policy.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_login_ip_policy.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_login_ip_policy IS '可选来源 IP 密码请求总量限制，不替代必要的账号组合防刷。';
COMMENT ON COLUMN freesia.sys_login_ip_policy.scope_key IS '全局唯一设置。';
COMMENT ON COLUMN freesia.sys_login_ip_policy.max_requests IS '窗口内最多请求数；null 表示不限制。';
COMMENT ON COLUMN freesia.sys_login_ip_policy.window_seconds IS '统计窗口秒数，1–86400。';
COMMENT ON COLUMN freesia.sys_login_ip_policy.version IS '保存后的配置版本。';
INSERT INTO freesia.sys_login_ip_policy(scope_key) VALUES ('global');

CREATE TABLE freesia.sys_bootstrap (
    purpose varchar(32) PRIMARY KEY CHECK (purpose = 'first-super'),
    account_id uuid REFERENCES freesia.sys_account(id),
    completed_at timestamptz,
    CHECK ((account_id IS NULL) = (completed_at IS NULL)),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_bootstrap.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_bootstrap.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_bootstrap IS '首位超管的一次性初始化标记；命令通过行锁保证并发执行只能完成一次。';
COMMENT ON COLUMN freesia.sys_bootstrap.purpose IS '初始化用途主键，固定为 first-super。';
COMMENT ON COLUMN freesia.sys_bootstrap.account_id IS '初始化成功的超管账号主键；尚未完成时为空，引用 sys_account。';
COMMENT ON COLUMN freesia.sys_bootstrap.completed_at IS '初始化完成时间，带时区；与 account_id 同时为空或同时有值；命令拒绝再次初始化已完成的记录。';
-- 仅预置未完成标记；账号和密码必须通过服务器 bootstrap-admin 命令创建。
INSERT INTO freesia.sys_bootstrap(purpose) VALUES ('first-super');

-- 最小产品导航与权限种子；只翻译显示文案，路由、权限码和角色编码保持稳定。
INSERT INTO freesia.sys_menu(name, menu_type, title, path, component, icon, sort) VALUES
    ('Dashboard', 'menu', '仪表盘', '/dashboard', '/index/index', 'ri:pie-chart-line', 10);
INSERT INTO freesia.sys_menu(parent_id, name, menu_type, title, path, component, fixed_tab, sort)
SELECT id, 'Console', 'menu', '工作台', 'console', '/dashboard/console', true, 10
FROM freesia.sys_menu WHERE name='Dashboard';
INSERT INTO freesia.sys_menu(name,menu_type,title,path,component,icon,sort) VALUES
    ('LogManagement','menu','日志管理','/log','/index/index','ri:file-list-3-line',90);
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,keep_alive,sort)
SELECT root.id,page.name,'menu',page.title,page.path,page.component,true,page.sort
FROM freesia.sys_menu root CROSS JOIN (VALUES
    ('LoginLog','登录日志','login','/system/log/login',1),
    ('OperationLog','操作日志','operation','/system/log/operation',2),
    ('ApiLog','访问日志','api','/system/log/api',3)
) AS page(name,title,path,component,sort) WHERE root.name='LogManagement';
INSERT INTO freesia.sys_menu(name, menu_type, title, auth_mark, is_hide, sort) VALUES
    ('AccountRead', 'button', '查询账号', 'system:account:query', true, 0),
    ('RoleRead', 'button', '查询角色', 'system:role:query', true, 0),
    ('MenuRead', 'button', '查询菜单', 'system:menu:query', true, 0),
    ('VerificationRead', 'button', '查询验证设置', 'system:verification:query', true, 0);
INSERT INTO freesia.sys_menu(name,menu_type,title,auth_mark,is_hide,sort) VALUES
    ('OrganizationRead','button','查询组织','system:organization:query',true,0),
    ('OrganizationCreate','button','组织创建','system:organization:create',true,141);
INSERT INTO freesia.sys_menu(name,menu_type,title,auth_mark,is_hide,sort) VALUES
    ('OrganizationUpdate','button','编辑组织','system:organization:update',true,142),
    ('OrganizationDelete','button','删除组织','system:organization:delete',true,143);
INSERT INTO freesia.sys_menu(name,menu_type,title,path,component,auth_mark,sort) VALUES
    ('Organization','menu','组织架构','/system/organization','/system/organization','system:organization:view',50);
INSERT INTO freesia.sys_menu(name,menu_type,title,path,component,icon,sort) VALUES ('System','menu','系统管理','/system','/index/index','ri:apps-2-line',30);
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,sort) SELECT id,'Account','menu','账号管理','account','/system/account',10 FROM freesia.sys_menu WHERE name='System';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,sort) SELECT id,'Role','menu','角色管理','role','/system/role',20 FROM freesia.sys_menu WHERE name='System';
UPDATE freesia.sys_menu SET parent_id=(SELECT id FROM freesia.sys_menu WHERE name='System'),path='organization',sort=30 WHERE name='Organization';
INSERT INTO freesia.sys_menu(name,menu_type,title,auth_mark,is_hide,sort) VALUES
    ('AccountCreate','button','账号创建','system:account:create',true,160),
    ('AccountUpdate','button','账号编辑','system:account:update',true,161),
    ('AccountAssign','button','分配角色','system:account:assign-role',true,162),
    ('AccountEnable','button','启用账号','system:account:enable',true,164),
    ('AccountDisable','button','停用账号','system:account:disable',true,165),
    ('AccountDelete','button','删除账号','system:account:delete',true,166),
    ('AccountResetPassword','button','重置密码','system:account:reset-password',true,167),
    ('AccountTransfer','button','组织调动','system:account:transfer',true,163),
    ('RoleCreate','button','角色创建','system:role:create',true,164),
    ('RoleUpdate','button','角色编辑','system:role:update',true,165),
    ('RoleStatus','button','角色启停','system:role:status',true,166),
    ('RolePermission','button','角色授权','system:role:permission',true,167),
    ('RoleDelete','button','删除角色','system:role:delete',true,169);
INSERT INTO freesia.sys_menu(name,menu_type,title,auth_mark,is_hide,sort) VALUES ('FileRead','button','查询文件','system:file:query',true,180);
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,sort)
SELECT id,'Menus','menu','菜单管理','menu','/system/menu',40 FROM freesia.sys_menu WHERE name='System';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort)
SELECT menu.id,action.name,'button',action.title,action.auth_mark,action.sort
FROM freesia.sys_menu menu CROSS JOIN (VALUES
    ('MenuCreate','新增菜单','system:menu:create',10),
    ('MenuUpdate','编辑菜单','system:menu:update',20),
    ('MenuDelete','删除菜单','system:menu:delete',30)
) AS action(name,title,auth_mark,sort) WHERE menu.name='Menus';
UPDATE freesia.sys_menu SET parent_id=(SELECT id FROM freesia.sys_menu WHERE name='Menus') WHERE name='MenuRead';
-- 将旧的根级按钮挂到已有页面，维护树、删除校验与授权选项使用相同父子关系。
UPDATE freesia.sys_menu action SET parent_id=page.id FROM freesia.sys_menu page
WHERE action.menu_type='button' AND action.parent_id IS NULL AND page.menu_type='menu'
  AND lower(page.name)=split_part(action.auth_mark,':',2);
-- 邮箱、存储和配置独立导航；邮箱与分组分别授权。
INSERT INTO freesia.sys_menu(name,menu_type,title,path,component,icon,sort) VALUES
    ('MailManagement','menu','邮箱管理','/mail','/index/index','ri:mail-line',50),
    ('StorageManagement','menu','存储管理','/storage','/index/index','ri:database-2-line',60),
    ('Config','menu','配置管理','/config','/index/index','ri:settings-3-line',70);
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,keep_alive,sort)
SELECT root.id,page.name,'menu',page.title,page.path,page.component,true,page.sort FROM freesia.sys_menu root CROSS JOIN (VALUES
    ('MailAccount','邮箱配置','mail-account','/config/mail-account',1),
    ('MailGroup','邮箱分组','mail-group','/config/mail-group',2),
    ('EmailTemplate','邮件模版','mail-template','/config/mail-template',3),
    ('MailRecord','发送记录','mail-record','/config/mail-record',4)
) AS page(name,title,path,component,sort) WHERE root.name='MailManagement';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort)
SELECT page.id,action.name,'button',action.title,action.auth_mark,action.sort FROM freesia.sys_menu page JOIN (VALUES
    ('MailAccount','MailAccountQuery','查询发件账号','system:mail-account:query',1),
    ('MailAccount','MailAccountCreate','新增发件账号','system:mail-account:create',2),
    ('MailAccount','MailAccountUpdate','编辑发件账号','system:mail-account:update',3),
    ('MailAccount','MailAccountDelete','删除发件账号','system:mail-account:delete',4),
    ('MailAccount','MailAccountEnable','启停发件账号','system:mail-account:enable',5),
    ('MailAccount','MailAccountTest','测试发件账号','system:mail-account:test',6),
    ('MailGroup','MailGroupQuery','查询发件分组','system:mail-group:query',1),
    ('MailGroup','MailGroupCreate','新增发件分组','system:mail-group:create',2),
    ('MailGroup','MailGroupUpdate','编辑发件分组','system:mail-group:update',3),
    ('MailGroup','MailGroupEnable','启停发件分组','system:mail-group:enable',4),
    ('MailGroup','MailGroupDelete','删除发件分组','system:mail-group:delete',5),
    ('EmailTemplate','MailTemplateQuery','查询邮件模板','system:mail-template:query',11),
    ('EmailTemplate','MailTemplateCreate','新增邮件模板','system:mail-template:create',12),
    ('EmailTemplate','MailTemplateUpdate','编辑邮件模板','system:mail-template:update',13),
    ('EmailTemplate','MailTemplateDelete','删除邮件模板','system:mail-template:delete',14),
    ('EmailTemplate','MailTemplateEnable','启停邮件模板','system:mail-template:enable',15),
    ('EmailTemplate','MailTemplateEditor','邮件编辑器','system:mail-template:editor',16),
    ('MailRecord','MailRecordQuery','查询发送记录','system:mail-record:query',16)
) AS action(page,name,title,auth_mark,sort) ON page.name=action.page;

INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort)
SELECT page.id,action.name,'button',action.title,action.auth_mark,action.sort
FROM freesia.sys_menu page JOIN (VALUES
    ('LoginLog','LoginLogQuery','查询登录日志','system:log:login:query',0),
    ('LoginLog','LoginLogArchive','归档登录日志','system:log:login:archive',1),
    ('OperationLog','OperationLogQuery','查询操作日志','system:log:operation:query',0),
    ('OperationLog','OperationLogArchive','归档操作日志','system:log:operation:archive',1),
    ('ApiLog','ApiLogQuery','查询访问日志','system:log:api:query',0),
    ('ApiLog','ApiLogArchive','归档访问日志','system:log:api:archive',1)
) AS action(page,name,title,auth_mark,sort) ON page.name=action.page;

-- 审计模块拥有独立快照；不建立跨模块外键，不保留任何登录凭据。
-- 登录与退出审计快照；不关联账号外键，不保存密码或 Access/Refresh 凭据。
CREATE TABLE freesia.sys_login_log (
    id uuid DEFAULT uuidv7() PRIMARY KEY,
    account_id uuid,
    username varchar(50),
    session_id varchar(64),
    event_type varchar(16) NOT NULL CHECK (event_type IN ('LOGIN','LOGOUT')),
    login_method varchar(16) NOT NULL DEFAULT 'password',
    stage varchar(24) NOT NULL DEFAULT 'password',
    result integer NOT NULL CHECK (result IN (0,1)),
    outcome_code varchar(80) NOT NULL,
    client_ip inet NOT NULL,
    trace_id varchar(64),
    user_agent varchar(512),
    country_name varchar(120),
    province_name varchar(120),
    city_name varchar(120),
    isp varchar(160),
    country_code varchar(8),
    event_time timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    organization_id uuid,
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_login_log.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_login_log.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_login_log IS '登录与退出审计快照；不关联账号外键，不保存密码或 Access/Refresh 凭据。';
COMMENT ON COLUMN freesia.sys_login_log.organization_id IS '事件发生时主体所在组织的快照，可空，不随调动重算。';
COMMENT ON COLUMN freesia.sys_login_log.id IS '审计主键，由 PostgreSQL uuidv7() 生成。';
COMMENT ON COLUMN freesia.sys_login_log.account_id IS '可空的账号主键快照；未知账号失败可为空，不因账号删除丢失审计。';
COMMENT ON COLUMN freesia.sys_login_log.username IS '可空的登录名快照，最多 50 字符。';
COMMENT ON COLUMN freesia.sys_login_log.session_id IS '可空的会话标识快照，用于关联与退出去重；不是可用于认证的 Token。';
COMMENT ON COLUMN freesia.sys_login_log.event_type IS '事件类型：LOGIN 为登录，LOGOUT 为退出。';
COMMENT ON COLUMN freesia.sys_login_log.login_method IS '认证方式稳定码；当前密码登录记录为 password。';
COMMENT ON COLUMN freesia.sys_login_log.stage IS '认证阶段稳定码；当前密码验证阶段为 password。';
COMMENT ON COLUMN freesia.sys_login_log.result IS '事件结果：1 为成功，0 为失败；语义不随查看者语言改变。';
COMMENT ON COLUMN freesia.sys_login_log.outcome_code IS '稳定的结果原因码，用于排查，不存本地化错误文案。';
COMMENT ON COLUMN freesia.sys_login_log.client_ip IS '统一可信代理规则解析的客户端 IPv4/IPv6 字面量，禁止 DNS 解析。';
COMMENT ON COLUMN freesia.sys_login_log.trace_id IS '可空的请求 Trace ID，关联应用日志。';
COMMENT ON COLUMN freesia.sys_login_log.user_agent IS '经校验的 User-Agent，最多 512 个字符，仅详情展示。缺少安全原文时可仅存浏览器、系统和设备分类。';
COMMENT ON COLUMN freesia.sys_login_log.country_name IS '可空的离线归属地国家名称，仅为历史数据排查信息。';
COMMENT ON COLUMN freesia.sys_login_log.province_name IS '可空的离线归属地省/州名称。';
COMMENT ON COLUMN freesia.sys_login_log.city_name IS '可空的离线归属地城市名称。';
COMMENT ON COLUMN freesia.sys_login_log.isp IS '可空的离线归属地网络运营商信息。';
COMMENT ON COLUMN freesia.sys_login_log.country_code IS '可空的离线归属地国家编码。';
COMMENT ON COLUMN freesia.sys_login_log.event_time IS '事件实际发生时间，带时区；与 UUID 共同用于稳定排序。';
COMMENT ON COLUMN freesia.sys_login_log.created_at IS '审计入库时间，带时区；默认当前事务时间。';
CREATE INDEX ix_login_log_time ON freesia.sys_login_log(event_time DESC,id DESC);
COMMENT ON INDEX freesia.ix_login_log_time IS '按事件时间与 UUID 倒序查询审计；排序与数据库 UUID 顺序一致。';
CREATE INDEX ix_login_log_session ON freesia.sys_login_log(session_id,event_time DESC,id DESC);
COMMENT ON INDEX freesia.ix_login_log_session IS '按会话标识查询事件，并按事件时间倒序读取。';

-- 管理操作审计快照；账号与目标保留标识，不建立跨模块外键。
CREATE TABLE freesia.sys_operation_log (
    id uuid DEFAULT uuidv7() PRIMARY KEY,
    actor_id uuid,
    action varchar(100) NOT NULL,
    target_type varchar(80),
    target_id varchar(100),
    result integer NOT NULL CHECK (result IN (0,1)),
    outcome_code varchar(80) NOT NULL,
    trace_id varchar(64),
    source_ip varchar(45),
    correlation_id uuid,
    operation_context jsonb CHECK (jsonb_typeof(operation_context) = 'object' AND octet_length(operation_context::text) <= 2048),
    occurred_at timestamptz NOT NULL,
    cost_time_ms bigint CHECK (cost_time_ms >= 0),
    username varchar(50),
    organization_id uuid,
    session_id varchar(64),
    user_agent varchar(512),
    country_name varchar(120),
    province_name varchar(120),
    city_name varchar(120),
    isp varchar(160),
    country_code varchar(8),
    created_at timestamptz NOT NULL DEFAULT now(),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_operation_log.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_operation_log.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_operation_log IS '管理操作审计快照；账号与目标保留标识，不建立跨模块外键。';
COMMENT ON COLUMN freesia.sys_operation_log.cost_time_ms IS '操作开始至审计事件的耗时（毫秒），没有计时信息时为空。';
COMMENT ON COLUMN freesia.sys_operation_log.username IS '已识别账号的登录名快照，可空。';
COMMENT ON COLUMN freesia.sys_operation_log.organization_id IS '事件发生时主体所在组织的快照，可空，不随调动重算。';
COMMENT ON COLUMN freesia.sys_operation_log.session_id IS '经过服务端核验的会话标识，可空，不能用于认证。';
COMMENT ON COLUMN freesia.sys_operation_log.user_agent IS '经校验的 User-Agent，最多 512 个字符，仅详情展示。缺少安全原文时可仅存浏览器、系统和设备分类。';
COMMENT ON COLUMN freesia.sys_operation_log.country_name IS '离线解析的国家名称，未知时为空。';
COMMENT ON COLUMN freesia.sys_operation_log.province_name IS '离线解析的省或州，可空。';
COMMENT ON COLUMN freesia.sys_operation_log.city_name IS '离线解析的城市，可空。';
COMMENT ON COLUMN freesia.sys_operation_log.isp IS '离线解析的运营商，可空。';
COMMENT ON COLUMN freesia.sys_operation_log.country_code IS '离线国家编码，可空。';
COMMENT ON COLUMN freesia.sys_operation_log.created_at IS '入库时间，UTC。';
COMMENT ON COLUMN freesia.sys_operation_log.id IS '操作审计主键，由 PostgreSQL uuidv7() 生成。';
COMMENT ON COLUMN freesia.sys_operation_log.actor_id IS '可空的操作者账号主键快照。';
COMMENT ON COLUMN freesia.sys_operation_log.action IS '稳定的操作标识，不存本地化动作句子。';
COMMENT ON COLUMN freesia.sys_operation_log.target_type IS '可空的操作目标类型稳定码。';
COMMENT ON COLUMN freesia.sys_operation_log.target_id IS '可空的目标标识快照；实体 UUID 使用字符串。';
COMMENT ON COLUMN freesia.sys_operation_log.result IS '操作结果：1 为成功，0 为失败。';
COMMENT ON COLUMN freesia.sys_operation_log.outcome_code IS '稳定的结果原因码，不存本地化错误文案。';
COMMENT ON COLUMN freesia.sys_operation_log.trace_id IS '可空的请求 Trace ID，关联应用日志。';
COMMENT ON COLUMN freesia.sys_operation_log.occurred_at IS '操作实际发生时间，带时区。';

-- 退出重试只补写同一次撤销事件，不重复记录成功退出。
CREATE UNIQUE INDEX uk_login_log_logout_session ON freesia.sys_login_log(session_id)
WHERE event_type='LOGOUT' AND session_id IS NOT NULL;
COMMENT ON INDEX freesia.uk_login_log_logout_session IS '同一非空 session_id 最多一条 LOGOUT，保证退出重试审计不重复。';

COMMENT ON COLUMN freesia.sys_operation_log.source_ip IS '可信客户端来源，系统任务为空。';
COMMENT ON COLUMN freesia.sys_operation_log.correlation_id IS '可空业务事实关联，独立于可复用的请求 Trace。';
COMMENT ON COLUMN freesia.sys_operation_log.operation_context IS '可选的白名单业务快照，不记录请求、凭据或异常消息。';

CREATE INDEX ix_login_log_trace ON freesia.sys_login_log(trace_id,event_time DESC,id DESC);
COMMENT ON INDEX freesia.ix_login_log_trace IS 'trace_id 等值筛选后按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_login_log_account ON freesia.sys_login_log(account_id,event_time DESC,id DESC);
COMMENT ON INDEX freesia.ix_login_log_account IS 'account_id 等值筛选后按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_login_log_org ON freesia.sys_login_log(organization_id,event_time DESC,id DESC);
COMMENT ON INDEX freesia.ix_login_log_org IS 'organization_id 等值筛选后按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_operation_log_time ON freesia.sys_operation_log(occurred_at DESC,id DESC);
COMMENT ON INDEX freesia.ix_operation_log_time IS '按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_operation_log_session ON freesia.sys_operation_log(session_id,occurred_at DESC,id DESC);
COMMENT ON INDEX freesia.ix_operation_log_session IS 'session_id 等值筛选后按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_operation_log_trace ON freesia.sys_operation_log(trace_id,occurred_at DESC,id DESC);
COMMENT ON INDEX freesia.ix_operation_log_trace IS 'trace_id 等值筛选后按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_operation_log_account ON freesia.sys_operation_log(actor_id,occurred_at DESC,id DESC);
COMMENT ON INDEX freesia.ix_operation_log_account IS 'actor_id 等值筛选后按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_operation_log_org ON freesia.sys_operation_log(organization_id,occurred_at DESC,id DESC);
COMMENT ON INDEX freesia.ix_operation_log_org IS 'organization_id 等值筛选后按事件时间、UUID 倒序翻页。';

CREATE TABLE freesia.sys_api_log (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    account_id uuid,
    username varchar(50),
    organization_id uuid,
    session_id varchar(64),
    user_agent varchar(512),
    country_name varchar(120),
    province_name varchar(120),
    city_name varchar(120),
    isp varchar(160),
    country_code varchar(8),
    created_at timestamptz NOT NULL DEFAULT now(),
    trace_id varchar(64),
    client_ip inet NOT NULL,
    request_method varchar(12) NOT NULL,
    request_uri varchar(512) NOT NULL,
    http_status integer NOT NULL CHECK (http_status BETWEEN 100 AND 599),
    business_code integer,
    result integer NOT NULL CHECK (result IN (0,1)),
    cost_time_ms bigint NOT NULL CHECK (cost_time_ms >= 0),
    request_size bigint,
    response_size bigint,
    api_time timestamptz NOT NULL,
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_api_log.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_api_log.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_api_log IS '异步采集的 API 访问快照，无请求或响应正文。';
COMMENT ON COLUMN freesia.sys_api_log.id IS '数据库生成的 UUIDv7。';
COMMENT ON COLUMN freesia.sys_api_log.account_id IS '可空账号标识，匿名请求不指定归属。';
COMMENT ON COLUMN freesia.sys_api_log.username IS '已识别账号的登录名快照，可空。';
COMMENT ON COLUMN freesia.sys_api_log.organization_id IS '事件发生时主体所在组织的快照，可空，不随调动重算。';
COMMENT ON COLUMN freesia.sys_api_log.session_id IS '经过服务端核验的会话标识，可空，不能用于认证。';
COMMENT ON COLUMN freesia.sys_api_log.user_agent IS '经校验的 User-Agent，最多 512 个字符，仅详情展示。缺少安全原文时可仅存浏览器、系统和设备分类。';
COMMENT ON COLUMN freesia.sys_api_log.country_name IS '离线解析的国家名称，未知时为空。';
COMMENT ON COLUMN freesia.sys_api_log.province_name IS '离线解析的省或州，可空。';
COMMENT ON COLUMN freesia.sys_api_log.city_name IS '离线解析的城市，可空。';
COMMENT ON COLUMN freesia.sys_api_log.isp IS '离线解析的运营商，可空。';
COMMENT ON COLUMN freesia.sys_api_log.country_code IS '离线国家编码，可空。';
COMMENT ON COLUMN freesia.sys_api_log.created_at IS '入库时间，UTC。';
COMMENT ON COLUMN freesia.sys_api_log.trace_id IS '请求的 Trace ID，可空。';
COMMENT ON COLUMN freesia.sys_api_log.client_ip IS '按可信代理配置解析的 IP 字面量。';
COMMENT ON COLUMN freesia.sys_api_log.request_method IS 'HTTP 方法，未识别时为 OTHER。';
COMMENT ON COLUMN freesia.sys_api_log.request_uri IS '服务端路由模式，不含路径实参或查询串。';
COMMENT ON COLUMN freesia.sys_api_log.http_status IS 'HTTP 响应状态码。';
COMMENT ON COLUMN freesia.sys_api_log.business_code IS 'JSON 信封的业务码，非信封响应可空。';
COMMENT ON COLUMN freesia.sys_api_log.result IS '成功为 1，错误为 0。';
COMMENT ON COLUMN freesia.sys_api_log.cost_time_ms IS '单调时钟测量耗时，毫秒。';
COMMENT ON COLUMN freesia.sys_api_log.request_size IS '已知的请求长度，字节，未知时为空。';
COMMENT ON COLUMN freesia.sys_api_log.response_size IS '已知的响应长度，字节，未知时为空。';
COMMENT ON COLUMN freesia.sys_api_log.api_time IS '请求开始时间，UTC。';
CREATE INDEX ix_api_log_time ON freesia.sys_api_log(api_time DESC,id DESC);
COMMENT ON INDEX freesia.ix_api_log_time IS '按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_api_log_session ON freesia.sys_api_log(session_id,api_time DESC,id DESC);
COMMENT ON INDEX freesia.ix_api_log_session IS 'session_id 等值筛选后按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_api_log_trace ON freesia.sys_api_log(trace_id,api_time DESC,id DESC);
COMMENT ON INDEX freesia.ix_api_log_trace IS 'trace_id 等值筛选后按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_api_log_account ON freesia.sys_api_log(account_id,api_time DESC,id DESC);
COMMENT ON INDEX freesia.ix_api_log_account IS 'account_id 等值筛选后按事件时间、UUID 倒序翻页。';
CREATE INDEX ix_api_log_org ON freesia.sys_api_log(organization_id,api_time DESC,id DESC);
COMMENT ON INDEX freesia.ix_api_log_org IS 'organization_id 等值筛选后按事件时间、UUID 倒序翻页。';

CREATE TABLE freesia.mail_group (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    name varchar(120) NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    sort integer NOT NULL DEFAULT 0,
    remark varchar(500),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    deleted boolean NOT NULL DEFAULT false,
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.mail_group.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.mail_group.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.mail_group IS '发件分组；停用整组阻止正常投递，不妨碍授权试发。';
COMMENT ON COLUMN freesia.mail_group.id IS '实体主键，由数据库生成 UUIDv7。';
COMMENT ON COLUMN freesia.mail_group.name IS '管理员设置的显示名称。';
COMMENT ON COLUMN freesia.mail_group.enabled IS '是否允许本组参与正常投递。';
COMMENT ON COLUMN freesia.mail_group.sort IS '列表顺序，值小的排在前面。';
COMMENT ON COLUMN freesia.mail_group.remark IS '可空管理备注，不用于投递。';
COMMENT ON COLUMN freesia.mail_group.created_at IS '首次创建时间，不随后续编辑变化。';
COMMENT ON COLUMN freesia.mail_group.updated_at IS '最近一次已提交变更的时间。';
COMMENT ON COLUMN freesia.mail_group.deleted IS '逻辑删除后不再可选，不级联删除历史事实。';

INSERT INTO freesia.mail_group(name, sort) VALUES ('默认分组', 1);

CREATE TABLE freesia.mail_account (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    group_id uuid NOT NULL REFERENCES freesia.mail_group(id),
    name varchar(120) NOT NULL,
    username varchar(320) NOT NULL,
    secret_cipher text NOT NULL,
    secret_key_version varchar(80) NOT NULL,
    from_address varchar(320) NOT NULL,
    from_name varchar(120),
    reply_to varchar(320),
    host varchar(255) NOT NULL,
    port integer NOT NULL CHECK (port BETWEEN 1 AND 65535),
    tls_mode varchar(20) NOT NULL CHECK (tls_mode IN ('TLS','STARTTLS')),
    priority integer NOT NULL DEFAULT 100 CHECK (priority BETWEEN 0 AND 9999),
    enabled boolean NOT NULL DEFAULT true,
    remark varchar(500),
    config_version bigint NOT NULL DEFAULT 1 CHECK (config_version > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    deleted boolean NOT NULL DEFAULT false,
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.mail_account.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.mail_account.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.mail_account IS 'SMTP 发件配置；凭据密钥只由部署端提供。';
COMMENT ON COLUMN freesia.mail_account.id IS '实体主键，由数据库生成 UUIDv7。';
COMMENT ON COLUMN freesia.mail_account.group_id IS '每个账号所属的唯一分组。';
COMMENT ON COLUMN freesia.mail_account.name IS '管理员设置的显示名称。';
COMMENT ON COLUMN freesia.mail_account.username IS 'TLS 认证用户名，不一定是邮箱地址。';
COMMENT ON COLUMN freesia.mail_account.secret_cipher IS '带随机 nonce 的认证密文，永不通过查询返回。';
COMMENT ON COLUMN freesia.mail_account.secret_key_version IS '加密时的部署密钥版本。';
COMMENT ON COLUMN freesia.mail_account.from_address IS '实际发件人 ASCII 邮箱地址。';
COMMENT ON COLUMN freesia.mail_account.from_name IS '可空的发件人显示名，支持 Unicode。';
COMMENT ON COLUMN freesia.mail_account.reply_to IS '可选回复地址，与认证用户名无关。';
COMMENT ON COLUMN freesia.mail_account.host IS '管理员确认的 SMTP 服务主机。';
COMMENT ON COLUMN freesia.mail_account.port IS '显式配置的 SMTP TCP 端口，不能用于推断 TLS 模式。';
COMMENT ON COLUMN freesia.mail_account.tls_mode IS '连接即 TLS 或强制 STARTTLS，均验证主机名。';
COMMENT ON COLUMN freesia.mail_account.priority IS '主备优先级，小值优先，同值按创建先后。';
COMMENT ON COLUMN freesia.mail_account.enabled IS '是否允许正常投递；授权试发仍可指定停用账号。';
COMMENT ON COLUMN freesia.mail_account.remark IS '可空管理备注，不用于投递。';
COMMENT ON COLUMN freesia.mail_account.config_version IS '有效配置代数，迟到结果不可更改更新后的健康状态。';
COMMENT ON COLUMN freesia.mail_account.created_at IS '首次创建时间，不随后续编辑变化。';
COMMENT ON COLUMN freesia.mail_account.updated_at IS '最近一次已提交变更的时间。';
COMMENT ON COLUMN freesia.mail_account.deleted IS '逻辑删除后不再可选，不级联删除历史事实。';

CREATE TABLE freesia.mail_health (
    account_id uuid PRIMARY KEY REFERENCES freesia.mail_account(id),
    config_version bigint NOT NULL CHECK (config_version > 0),
    epoch bigint NOT NULL DEFAULT 0,
    fail_count integer NOT NULL DEFAULT 0 CHECK (fail_count >= 0),
    avoid_until timestamptz,
    trial_id uuid,
    trial_owner varchar(100),
    trial_started_at timestamptz,
    CHECK ((trial_id IS NULL) = (trial_owner IS NULL) AND (trial_id IS NULL) = (trial_started_at IS NULL)),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.mail_health.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.mail_health.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.mail_health IS '共享发件账号健康状态；不通过 TTL 解除试用占用。';
COMMENT ON COLUMN freesia.mail_health.account_id IS '每个发件账号唯一健康记录。';
COMMENT ON COLUMN freesia.mail_health.config_version IS '当前有效配置代数。';
COMMENT ON COLUMN freesia.mail_health.epoch IS '隔离进入暂避前仍在途的尝试。';
COMMENT ON COLUMN freesia.mail_health.fail_count IS '当前连续已确认账号自身故障次数。';
COMMENT ON COLUMN freesia.mail_health.avoid_until IS '可再次试用的最早时刻，不是旧试用结束证据。';
COMMENT ON COLUMN freesia.mail_health.trial_id IS '进行中恢复试用的占用标识，正常账号为空。';
COMMENT ON COLUMN freesia.mail_health.trial_owner IS '持有试用的执行实例，不根据心跳失效释放。';
COMMENT ON COLUMN freesia.mail_health.trial_started_at IS '本次试用占用时间，不作为租约期限。';

CREATE TABLE freesia.mail_template (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    name varchar(120) NOT NULL,
    purpose varchar(50) NOT NULL CHECK (purpose IN ('LOGIN_CODE','LOGIN_MFA_CODE','PASSWORD_RESET_CODE','BIND_EMAIL_CODE','REBIND_EMAIL_CODE','EMAIL_LOGIN_ENABLE_CODE','SENSITIVE_OPERATION_CODE','EMAIL_CHANGED_NOTICE','PASSWORD_CHANGED_NOTICE')),
    language varchar(2) NOT NULL CHECK (language IN ('zh','en')),
    subject varchar(500) NOT NULL,
    content text NOT NULL,
    layer_names jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(layer_names) = 'array'),
    enabled boolean NOT NULL DEFAULT false,
    sort integer NOT NULL DEFAULT 0,
    remark varchar(500),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    deleted boolean NOT NULL DEFAULT false,
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.mail_template.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.mail_template.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.mail_template IS '按用途和语言覆盖的自定义模板；只读内置文案不入此表。';
COMMENT ON COLUMN freesia.mail_template.id IS '实体主键，由数据库生成 UUIDv7。';
COMMENT ON COLUMN freesia.mail_template.name IS '管理员设置的显示名称。';
COMMENT ON COLUMN freesia.mail_template.purpose IS '固定用途，创建后不可修改。';
COMMENT ON COLUMN freesia.mail_template.language IS '调用方显式选择的收件语言。';
COMMENT ON COLUMN freesia.mail_template.subject IS '可包含白名单文字占位符的模板主题，不是发送记录。';
COMMENT ON COLUMN freesia.mail_template.content IS '校验后的正式模板 HTML，不含某次发送填入的变量。';
COMMENT ON COLUMN freesia.mail_template.layer_names IS '按区块顺序保存的编辑器图层名称，不用于邮件投递。';
COMMENT ON COLUMN freesia.mail_template.enabled IS '是否覆盖同用途、同语言内置模板；默认停用。';
COMMENT ON COLUMN freesia.mail_template.sort IS '列表顺序，值小的排在前面。';
COMMENT ON COLUMN freesia.mail_template.remark IS '可空管理备注，不用于投递。';
COMMENT ON COLUMN freesia.mail_template.created_at IS '首次创建时间，不随后续编辑变化。';
COMMENT ON COLUMN freesia.mail_template.updated_at IS '最近一次已提交变更的时间。';
COMMENT ON COLUMN freesia.mail_template.deleted IS '逻辑删除后不再可选，不级联删除历史事实。';

CREATE TABLE freesia.mail_message (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    purpose varchar(50) NOT NULL CHECK (purpose IN ('LOGIN_CODE','LOGIN_MFA_CODE','REGISTER_CODE','PASSWORD_RESET_CODE','BIND_EMAIL_CODE','REBIND_EMAIL_CODE','EMAIL_LOGIN_ENABLE_CODE','SENSITIVE_OPERATION_CODE','EMAIL_CHANGED_NOTICE','PASSWORD_CHANGED_NOTICE','NOTIFICATION','ACCOUNT_TEST')),
    language varchar(2) NOT NULL CHECK (language IN ('zh','en')),
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    result varchar(40) NOT NULL,
    acceptance varchar(30) NOT NULL,
    record_confirmed boolean NOT NULL DEFAULT true,
    execution_owner varchar(100),
    attempt_count integer DEFAULT 0 CHECK (attempt_count >= 0),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.mail_message.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.mail_message.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.mail_message IS '一封逻辑邮件一行的运行摘要，不存内容、不作为补投队列。';
COMMENT ON COLUMN freesia.mail_message.id IS '实体主键，由数据库生成 UUIDv7。';
COMMENT ON COLUMN freesia.mail_message.purpose IS '发送时的用途分类。';
COMMENT ON COLUMN freesia.mail_message.language IS '调用方显式选择的收件语言。';
COMMENT ON COLUMN freesia.mail_message.created_at IS '首次创建时间，不随后续编辑变化。';
COMMENT ON COLUMN freesia.mail_message.finished_at IS '有可信终态时的完成时间。';
COMMENT ON COLUMN freesia.mail_message.result IS '已知执行结果或明确的不明状态，不代表送达收件箱。';
COMMENT ON COLUMN freesia.mail_message.acceptance IS '任务是否实际受理，独立于 SMTP 结果。';
COMMENT ON COLUMN freesia.mail_message.record_confirmed IS '摘要所述结果是否已有可靠写入证据。';
COMMENT ON COLUMN freesia.mail_message.execution_owner IS '可空执行实例标识，仅用来关联可靠的进程结束证据；历史未知记录保持为空。';
COMMENT ON COLUMN freesia.mail_message.attempt_count IS '实际尝试次数，不能确认是否开始时为空。';

CREATE TABLE freesia.mail_target (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    message_id uuid NOT NULL REFERENCES freesia.mail_message(id),
    display_code varchar(16) NOT NULL CHECK (display_code ~ '^[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{16}$'),
    role varchar(3) NOT NULL CHECK (role IN ('TO','CC','BCC')),
    masked_address varchar(320) NOT NULL,
    result varchar(40) NOT NULL DEFAULT 'NOT_ATTEMPTED',
    UNIQUE (message_id,display_code),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.mail_target.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.mail_target.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.mail_target IS '本封邮件脱敏目标；没有完整收件地址或可跨封关联的指纹。';
COMMENT ON COLUMN freesia.mail_target.id IS '实体主键，由数据库生成 UUIDv7。';
COMMENT ON COLUMN freesia.mail_target.message_id IS '所属逻辑邮件。';
COMMENT ON COLUMN freesia.mail_target.display_code IS '安全随机的本封内编码，跨本封尝试稳定。';
COMMENT ON COLUMN freesia.mail_target.role IS '目标在 SMTP 信封中的收件、抄送或密送角色。';
COMMENT ON COLUMN freesia.mail_target.masked_address IS '仅首尾字符、下划线与小写域名，不存完整地址。';
COMMENT ON COLUMN freesia.mail_target.result IS '该目标最近一次可靠结果或显式不明。';

CREATE TABLE freesia.mail_attempt (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    message_id uuid NOT NULL REFERENCES freesia.mail_message(id),
    account_id uuid,
    account_name varchar(120),
    config_version bigint,
    health_epoch bigint,
    trial_id uuid,
    started_at timestamptz,
    finished_at timestamptz,
    result varchar(40) NOT NULL,
    safe_reason varchar(40),
    execution_owner varchar(100) NOT NULL,
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.mail_attempt.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.mail_attempt.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.mail_attempt IS '一次发送的最小前置记录及真实结果；准备不表示已经 SMTP 接收。';
COMMENT ON COLUMN freesia.mail_attempt.id IS '实体主键，由数据库生成 UUIDv7。';
COMMENT ON COLUMN freesia.mail_attempt.message_id IS '多次尝试归属同一封逻辑邮件。';
COMMENT ON COLUMN freesia.mail_attempt.account_id IS '发件账号身份快照，账号删除不影响历史。';
COMMENT ON COLUMN freesia.mail_attempt.account_name IS '实际选择发件配置的安全显示名快照。';
COMMENT ON COLUMN freesia.mail_attempt.config_version IS '创建尝试时观察到的配置代数。';
COMMENT ON COLUMN freesia.mail_attempt.health_epoch IS '创建尝试时观察到的暂避代数。';
COMMENT ON COLUMN freesia.mail_attempt.trial_id IS '本次恢复试用标识；普通投递为空。';
COMMENT ON COLUMN freesia.mail_attempt.started_at IS '开始信息可确认时的时间；准备阶段可为空。';
COMMENT ON COLUMN freesia.mail_attempt.finished_at IS '已确认结束的观察时间。';
COMMENT ON COLUMN freesia.mail_attempt.result IS '实际协议结果或明确的不明，不存原回应。';
COMMENT ON COLUMN freesia.mail_attempt.safe_reason IS '可空的稳定原因分类，不含原始地址或协议内容。';
COMMENT ON COLUMN freesia.mail_attempt.execution_owner IS '负责本尝试的执行实例身份，不以超时推断其退出。';

CREATE TABLE freesia.mail_attempt_target (
    attempt_id uuid NOT NULL REFERENCES freesia.mail_attempt(id),
    target_id uuid NOT NULL REFERENCES freesia.mail_target(id),
    result varchar(40) NOT NULL,
    PRIMARY KEY (attempt_id,target_id),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.mail_attempt_target.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.mail_attempt_target.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.mail_attempt_target IS '逐次尝试的目标事实；不将获得 RCPT 许可误报为正文已被接收。';
COMMENT ON COLUMN freesia.mail_attempt_target.attempt_id IS '该目标事实所属的尝试。';
COMMENT ON COLUMN freesia.mail_attempt_target.target_id IS '同封内跨尝试稳定的目标。';
COMMENT ON COLUMN freesia.mail_attempt_target.result IS '该目标的可靠阶段结果或未确认状态。';

CREATE UNIQUE INDEX mail_group_name ON freesia.mail_group(name) WHERE NOT deleted;
COMMENT ON INDEX freesia.mail_group_name IS '非删除分组名称唯一。';

CREATE UNIQUE INDEX mail_account_name ON freesia.mail_account(name) WHERE NOT deleted;
COMMENT ON INDEX freesia.mail_account_name IS '非删除账号名称唯一。';

CREATE INDEX mail_account_order ON freesia.mail_account(priority,created_at,id) WHERE enabled AND NOT deleted;
COMMENT ON INDEX freesia.mail_account_order IS '正常发送按优先级、创建顺序稳定选择。';

CREATE UNIQUE INDEX mail_template_enabled ON freesia.mail_template(purpose,language) WHERE enabled AND NOT deleted;
COMMENT ON INDEX freesia.mail_template_enabled IS '同用途同语言最多一条启用自定义覆盖。';

CREATE INDEX mail_message_order ON freesia.mail_message(created_at DESC,id DESC);
COMMENT ON INDEX freesia.mail_message_order IS '逻辑邮件按时间和主键稳定翻页。';

CREATE INDEX mail_attempt_message ON freesia.mail_attempt(message_id,id);
COMMENT ON INDEX freesia.mail_attempt_message IS '按逻辑邮件读取全部尝试。';

CREATE INDEX mail_attempt_sender ON freesia.mail_attempt(account_id,message_id);
COMMENT ON INDEX freesia.mail_attempt_sender IS '按参与尝试的发件账号筛选摘要。';

CREATE UNIQUE INDEX operation_correlation_action ON freesia.sys_operation_log(correlation_id,action) WHERE correlation_id IS NOT NULL;
COMMENT ON INDEX freesia.operation_correlation_action IS '一次业务关联下的一种审计事实只写一次。';

CREATE UNIQUE INDEX mail_template_name ON freesia.mail_template(name) WHERE NOT deleted;
COMMENT ON INDEX freesia.mail_template_name IS '非删除自定义模板的名称唯一。';

CREATE INDEX mail_message_open_owner ON freesia.mail_message(execution_owner COLLATE "C",id)
WHERE acceptance='ACCEPTED' AND finished_at IS NULL AND execution_owner IS NOT NULL;
COMMENT ON INDEX freesia.mail_message_open_owner IS '仅索引未结束且已受理的所有者，按本机命名空间和未完成邮件定位；历史终态不参与扫描。';

-- 账号安全与验证设置的实际能力。
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,sort)
SELECT id,'AccessControl','menu','访问控制','access-control','/settings/access-control',1 FROM freesia.sys_menu WHERE name='Config';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort) SELECT id,'AccessControlRead','button','查询访问控制','settings:access-control:query',10 FROM freesia.sys_menu WHERE name='AccessControl';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort) SELECT id,'AccessControlRecovery','button','修改密码找回开关','settings:access-control:forgot-password',20 FROM freesia.sys_menu WHERE name='AccessControl';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,sort)
SELECT id,'Verification','menu','验证设置','verification-settings','/settings/verification-settings',2 FROM freesia.sys_menu WHERE name='Config';
UPDATE freesia.sys_menu SET parent_id=(SELECT id FROM freesia.sys_menu WHERE name='Verification') WHERE name='VerificationRead';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort) SELECT id,'VerificationUpdate','button','修改验证设置','system:verification:update',20 FROM freesia.sys_menu WHERE name='Verification';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,sort)
SELECT id,'LogSettings','menu','日志设置','log-settings','/settings/log-settings',3 FROM freesia.sys_menu WHERE name='Config';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,sort)
SELECT id,'LogArchive','menu','归档记录','archive','/system/log/archive',4 FROM freesia.sys_menu WHERE name='LogManagement';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort)
SELECT page.id,action.name,'button',action.title,action.auth_mark,action.sort
FROM freesia.sys_menu page JOIN (VALUES
    ('AccessControl','AccessControlPasswordLogin','修改密码登录开关','settings:access-control:password-login',11),
    ('AccessControl','AccessControlEmailLogin','修改邮箱验证码登录开关','settings:access-control:email-login',12),
    ('LogSettings','LogSettingsQuery','查询日志设置','settings:log:query',0),
    ('LogSettings','LogSettingsRetention','修改日志保留设置','settings:log:retention',1),
    ('LogSettings','LogSettingsCleanup','修改自动清理设置','settings:log:cleanup',2),
    ('LogSettings','LogSettingsArchive','修改日志归档设置','settings:log:archive',3),
    ('LogArchive','LogArchiveQuery','查询归档记录','system:log:archive:query',0),
    ('LogArchive','LogArchiveDownload','下载归档文件','system:log:archive:download',1),
    ('LogArchive','LogArchiveRetry','重新归档','system:log:archive:retry',2)
) AS action(page,name,title,auth_mark,sort) ON page.name=action.page;
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort) SELECT id,'AccountResetTotp','button','重置 TOTP','system:account:reset-totp',180 FROM freesia.sys_menu WHERE name='Account';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort) SELECT id,'AccountDisableEmailMfa','button','关闭邮箱二次验证','system:account:disable-email-mfa',181 FROM freesia.sys_menu WHERE name='Account';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort) SELECT id,'AccountManageSecurityEmail','button','管理安全邮箱','system:account:manage-security-email',182 FROM freesia.sys_menu WHERE name='Account';

-- 共享存储：最多一个启用中的默认目标；位置变动追加版本，旧对象不搬迁。

CREATE TABLE freesia.sys_file_config (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    name varchar(100) NOT NULL,
    storage smallint NOT NULL CHECK (storage IN (1,10,11,12,20)),
    revision integer NOT NULL DEFAULT 1 CHECK (revision>0),
    enabled boolean NOT NULL DEFAULT true,
    is_default boolean NOT NULL DEFAULT false,
    remark varchar(500),
    deleted boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (NOT is_default OR (enabled AND NOT deleted)),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_file_config.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_file_config.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_file_config IS '系统共享存储目标，创建者不是授权范围。';
COMMENT ON COLUMN freesia.sys_file_config.id IS '配置 UUIDv7。';
COMMENT ON COLUMN freesia.sys_file_config.name IS '管理页显示名称。';
COMMENT ON COLUMN freesia.sys_file_config.storage IS '介质：1 数据库，10 本地，11 FTP，12 SFTP，20 S3。';
COMMENT ON COLUMN freesia.sys_file_config.revision IS '新写入使用的定位版本，从 1 开始。';
COMMENT ON COLUMN freesia.sys_file_config.enabled IS '允许新写入，停用不改变旧定位。';
COMMENT ON COLUMN freesia.sys_file_config.is_default IS '新上传唯一默认目标，允许暂缺。';
COMMENT ON COLUMN freesia.sys_file_config.remark IS '可空管理备注，不填凭据。';
COMMENT ON COLUMN freesia.sys_file_config.deleted IS '未被引用的配置可逻辑删除。';
COMMENT ON COLUMN freesia.sys_file_config.created_at IS '建立时间。';
COMMENT ON COLUMN freesia.sys_file_config.updated_at IS '最后修改时间。';

CREATE UNIQUE INDEX file_single_default ON freesia.sys_file_config(is_default) WHERE is_default;

CREATE TABLE freesia.sys_file_access (
    config_id uuid NOT NULL REFERENCES freesia.sys_file_config(id),
    authority varchar(600) NOT NULL,
    key_version varchar(80) NOT NULL,
    secret_cipher text NOT NULL,
    host_key text,
    PRIMARY KEY(config_id,authority),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_file_access.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_file_access.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_file_access IS '按配置和远端分别维护现行凭据。';
COMMENT ON COLUMN freesia.sys_file_access.config_id IS '所属存储配置。';
COMMENT ON COLUMN freesia.sys_file_access.authority IS '认证端点；禁止跨端点复用凭据。';
COMMENT ON COLUMN freesia.sys_file_access.key_version IS '部署密钥版本。';
COMMENT ON COLUMN freesia.sys_file_access.secret_cipher IS '包含随机数的认证密文。';
COMMENT ON COLUMN freesia.sys_file_access.host_key IS '受信任的 SFTP 主机公钥，不是私钥。';

CREATE TABLE freesia.sys_file_config_revision (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    config_id uuid NOT NULL REFERENCES freesia.sys_file_config(id),
    revision integer NOT NULL CHECK (revision>0),
    base_path varchar(500) NOT NULL,
    authority varchar(600),
    endpoint varchar(512),
    port integer CHECK (port BETWEEN 1 AND 65535),
    ftp_mode varchar(7) CHECK (ftp_mode IN ('Active','Passive')),
    bucket varchar(63),
    region varchar(64),
    path_style boolean NOT NULL DEFAULT false,
    FOREIGN KEY (config_id,authority) REFERENCES freesia.sys_file_access(config_id,authority),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(config_id,revision),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_file_config_revision.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_file_config_revision.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_file_config_revision IS '只追加的物理定位，凭据不进入位置。';
COMMENT ON COLUMN freesia.sys_file_config_revision.id IS '定位 UUIDv7，供对象引用。';
COMMENT ON COLUMN freesia.sys_file_config_revision.config_id IS '对应共享配置。';
COMMENT ON COLUMN freesia.sys_file_config_revision.revision IS '同一配置递增的版本号。';
COMMENT ON COLUMN freesia.sys_file_config_revision.base_path IS '本地相对目录、远端目录、S3 前缀；数据库使用空串。';
COMMENT ON COLUMN freesia.sys_file_config_revision.authority IS '凭据端点；本地、数据库及未配置凭据的远程示例为空。';
COMMENT ON COLUMN freesia.sys_file_config_revision.endpoint IS '主机或 S3 端点，不含凭据。';
COMMENT ON COLUMN freesia.sys_file_config_revision.port IS 'FTP 或 SFTP 端口。';
COMMENT ON COLUMN freesia.sys_file_config_revision.ftp_mode IS 'FTP 数据连接模式。';
COMMENT ON COLUMN freesia.sys_file_config_revision.bucket IS 'S3 私有桶。';
COMMENT ON COLUMN freesia.sys_file_config_revision.region IS 'S3 签名区域。';
COMMENT ON COLUMN freesia.sys_file_config_revision.path_style IS '是否使用 S3 路径寻址。';
COMMENT ON COLUMN freesia.sys_file_config_revision.created_at IS '此位置启用时间。';

-- 默认写入私有本地目录。远程示例不含凭据，首次配置后才能启用。
WITH configs AS (
    INSERT INTO freesia.sys_file_config(name, storage, enabled, is_default, remark) VALUES
        ('数据库存储', 1, true, false, '文件内容保存在 PostgreSQL 中。'),
        ('本地存储', 10, true, true, '文件保存在私有存储根目录下的 uploads 子目录。'),
        ('FTP 存储', 11, false, false, '示例：请修改主机、目录并填写账号和密码。'),
        ('SFTP 存储', 12, false, false, '示例：请修改主机、目录，核对主机公钥并填写账号和密码。'),
        ('S3 兼容存储', 20, false, false, '示例：请配置服务端点、存储桶、区域和访问密钥。')
    RETURNING id, storage, revision
)
INSERT INTO freesia.sys_file_config_revision(config_id, revision, base_path, endpoint, port, ftp_mode, bucket, region)
SELECT c.id, c.revision, t.base_path, t.endpoint, t.port, t.ftp_mode, t.bucket, t.region
FROM configs c JOIN (VALUES
    (1,  '',         NULL,                       NULL, NULL,      NULL,              NULL),
    (10, 'uploads',  NULL,                       NULL, NULL,      NULL,              NULL),
    (11, '/uploads', 'ftp.example.invalid',      21,   'Passive', NULL,              NULL),
    (12, '/uploads', 'sftp.example.invalid',     22,   NULL,      NULL,              NULL),
    (20, 'uploads',  'https://s3.example.invalid', NULL, NULL,    'freesia-uploads', 'us-east-1')
) AS t(storage, base_path, endpoint, port, ftp_mode, bucket, region) USING (storage);

CREATE TABLE freesia.sys_file_object (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    revision_id uuid NOT NULL REFERENCES freesia.sys_file_config_revision(id),
    purpose varchar(10) NOT NULL CHECK (purpose IN ('FILE','PROBE','AVATAR','DIRECT','ARCHIVE')),
    state varchar(16) NOT NULL CHECK (state IN ('WRITING','READY','DELETING','DELETE_FAILED','CLEANUP','DELETED')),
    size_bytes bigint CHECK (size_bytes>=0),
    content_type varchar(128),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (state<>'READY' OR (purpose IN ('FILE','AVATAR','ARCHIVE') AND size_bytes IS NOT NULL AND content_type IS NOT NULL)),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_file_object.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_file_object.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_file_object IS '存储操作台账；只有完整登记的普通文件才允许读取。';
COMMENT ON COLUMN freesia.sys_file_object.id IS '对象 UUIDv7，唯一受控存储键。';
COMMENT ON COLUMN freesia.sys_file_object.revision_id IS '不可变物理位置。';
COMMENT ON COLUMN freesia.sys_file_object.purpose IS '普通文件、探测、头像、直传暂存或私有日志归档。';
COMMENT ON COLUMN freesia.sys_file_object.state IS '写入中、完整、删除中、删除失败、待清理、已删除。';
COMMENT ON COLUMN freesia.sys_file_object.size_bytes IS '登记时确认的字节数，未完成可空。';
COMMENT ON COLUMN freesia.sys_file_object.content_type IS '受控响应类型，探测及未完成时可空。';
COMMENT ON COLUMN freesia.sys_file_object.updated_at IS '最后状态变化时间，用于追踪未完成操作。';

CREATE INDEX file_object_revision ON freesia.sys_file_object(revision_id) WHERE state<>'DELETED';

INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,keep_alive,sort)
SELECT id,'FileConfig','menu','存储配置','file-config','/config/file-config',true,2 FROM freesia.sys_menu WHERE name='StorageManagement';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort)
SELECT page.id,action.name,'button',action.title,action.auth_mark,action.sort FROM freesia.sys_menu page CROSS JOIN (VALUES
    ('FileConfigQuery','查询存储配置','system:file-config:query',1),
    ('FileConfigCreate','新增存储配置','system:file-config:create',2),
    ('FileConfigUpdate','修改存储配置','system:file-config:update',3),
    ('FileConfigEnable','启停存储','system:file-config:enable',4),
    ('FileConfigMaster','切换默认存储','system:file-config:master',5),
    ('FileConfigTest','测试存储','system:file-config:test',6),
    ('FileConfigDelete','删除存储配置','system:file-config:delete',7)
) AS action(name,title,auth_mark,sort) WHERE page.name='FileConfig';

CREATE TABLE freesia.sys_file (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    object_id uuid NOT NULL UNIQUE REFERENCES freesia.sys_file_object(id),
    name varchar(255) NOT NULL,
    uploader_id uuid NOT NULL,
    organization_id uuid,
    visibility varchar(8) NOT NULL DEFAULT 'private' CHECK (visibility IN ('private','public')),
    uploaded_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz,
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_file.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_file.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_file IS '独立的普通文件登记；内容相同不共享记录。';
COMMENT ON COLUMN freesia.sys_file.id IS '对外文件 UUIDv7，非存储键。';
COMMENT ON COLUMN freesia.sys_file.object_id IS '已完成存储对象的独占引用。';
COMMENT ON COLUMN freesia.sys_file.name IS '展示用文件名，不用于定位。';
COMMENT ON COLUMN freesia.sys_file.uploader_id IS '实际上传账号快照，账号删除不级联。';
COMMENT ON COLUMN freesia.sys_file.organization_id IS '上传时组织快照；无组织为空，调动不回写。';
COMMENT ON COLUMN freesia.sys_file.visibility IS '默认私有；只有明确公开时可匿名访问。';
COMMENT ON COLUMN freesia.sys_file.uploaded_at IS '完整登记时刻。';
COMMENT ON COLUMN freesia.sys_file.deleted_at IS '可空删除完成时刻。';

CREATE TABLE freesia.sys_file_direct (
    object_id uuid PRIMARY KEY REFERENCES freesia.sys_file_object(id),
    uploader_id uuid NOT NULL,
    name varchar(255) NOT NULL,
    expected_size bigint NOT NULL CHECK (expected_size>0),
    expires_at timestamptz NOT NULL,
    file_id uuid UNIQUE REFERENCES freesia.sys_file(id),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_file_direct.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_file_direct.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_file_direct IS '直传申请，不存签名地址或凭据。';
COMMENT ON COLUMN freesia.sys_file_direct.object_id IS '暂存对象，不能直接作为已登记文件。';
COMMENT ON COLUMN freesia.sys_file_direct.uploader_id IS '唯一允许完成上传的申请账号。';
COMMENT ON COLUMN freesia.sys_file_direct.name IS '申请时的展示文件名。';
COMMENT ON COLUMN freesia.sys_file_direct.expected_size IS '申报大小，登记前必须与实际存储核对。';
COMMENT ON COLUMN freesia.sys_file_direct.expires_at IS '完成期限及清理时间下界。';
COMMENT ON COLUMN freesia.sys_file_direct.file_id IS '成功后唯一关联登记，重复完成沿用。';

CREATE INDEX file_direct_expiry ON freesia.sys_file_direct(expires_at,object_id);

CREATE INDEX file_upload_order ON freesia.sys_file(uploaded_at DESC,id DESC) WHERE deleted_at IS NULL;
CREATE INDEX file_by_actor ON freesia.sys_file(uploader_id,uploaded_at DESC,id DESC) WHERE deleted_at IS NULL;
CREATE INDEX file_by_org ON freesia.sys_file(organization_id,uploaded_at DESC,id DESC) WHERE deleted_at IS NULL;

INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,path,component,keep_alive,sort)
SELECT id,'FileManage','menu','文件管理','file-manage','/system/file-manage',true,1 FROM freesia.sys_menu WHERE name='StorageManagement';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,auth_mark,sort)
SELECT page.id,action.name,'button',action.title,action.auth_mark,action.sort FROM freesia.sys_menu page CROSS JOIN (VALUES
    ('FileUpload','上传文件','system:file:upload',1),
    ('FileDownload','预览与下载文件','system:file:download',2),
    ('FileDelete','删除文件','system:file:delete',3),
    ('FilePublish','管理文件公开状态','system:file:publish',4)
) AS action(name,title,auth_mark,sort) WHERE page.name='FileManage';

UPDATE freesia.sys_menu SET parent_id=(SELECT id FROM freesia.sys_menu WHERE name='FileManage'),sort=0 WHERE name='FileRead';

CREATE TABLE freesia.sys_file_content (
    object_id uuid NOT NULL REFERENCES freesia.sys_file_object(id),
    chunk_no integer NOT NULL CHECK (chunk_no>=0),
    content bytea NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 262144),
    PRIMARY KEY(object_id,chunk_no),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_file_content.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_file_content.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_file_content IS '仅数据库介质使用，分块提交，未登记对象不可见。';
COMMENT ON COLUMN freesia.sys_file_content.object_id IS '受控对象，每次上传独立。';
COMMENT ON COLUMN freesia.sys_file_content.chunk_no IS '从零开始连续编号。';
COMMENT ON COLUMN freesia.sys_file_content.content IS '二进制块，最多 256 KiB。';

ALTER TABLE freesia.sys_profile ADD COLUMN avatar_file_id uuid;
COMMENT ON COLUMN freesia.sys_profile.avatar_file_id IS '可空头像文件引用；删除文件不阻塞，读取失败时回退到昵称或账号。';

CREATE TABLE freesia.sys_log_policy (
    scope_key text PRIMARY KEY DEFAULT 'global' CHECK (scope_key='global'),
    retention_days integer NOT NULL DEFAULT 180 CHECK (retention_days>=180),
    cleanup_enabled boolean NOT NULL DEFAULT true,
    cleanup_days integer NOT NULL DEFAULT 181 CHECK (cleanup_days>retention_days AND cleanup_days<=365000),
    config_id uuid,
    auto_archive boolean NOT NULL DEFAULT false CHECK (NOT auto_archive OR config_id IS NOT NULL),
    last_run date,
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_log_policy.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_log_policy.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_log_policy IS '全局日志保留与归档设置。';
COMMENT ON COLUMN freesia.sys_log_policy.scope_key IS '全局策略。';
COMMENT ON COLUMN freesia.sys_log_policy.retention_days IS '最低在线保留天数。';
COMMENT ON COLUMN freesia.sys_log_policy.cleanup_enabled IS '启用自动清理。';
COMMENT ON COLUMN freesia.sys_log_policy.cleanup_days IS '清理阈值，按完整 UTC 天数计算。';
COMMENT ON COLUMN freesia.sys_log_policy.config_id IS '归档存储配置，不使用默认配置兜底。';
COMMENT ON COLUMN freesia.sys_log_policy.auto_archive IS '清理前须归档。';
COMMENT ON COLUMN freesia.sys_log_policy.last_run IS '最近完成的 UTC 调度日。';
INSERT INTO freesia.sys_log_policy DEFAULT VALUES;

CREATE TABLE freesia.sys_log_archive (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    kind text NOT NULL CHECK (kind IN ('login','operation','api')),
    start_at timestamptz NOT NULL,
    end_at timestamptz NOT NULL CHECK (end_at>start_at),
    config_id uuid NOT NULL,
    config_name text NOT NULL,
    actor_id uuid,
    username text,
    retry_actor uuid,
    started_at timestamptz,
    retry_at timestamptz,
    retry_count integer NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    state text NOT NULL DEFAULT 'QUEUED' CHECK (state IN ('QUEUED','RUNNING','DONE','FAILED')),
    expected bigint NOT NULL CHECK (expected>0),
    processed bigint NOT NULL DEFAULT 0,
    size_bytes bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    lease uuid,
    lease_until timestamptz,
    failure text,
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_log_archive.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_log_archive.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_log_archive IS '持久化日志归档任务。';
COMMENT ON COLUMN freesia.sys_log_archive.id IS '归档编号。';
COMMENT ON COLUMN freesia.sys_log_archive.kind IS '日志类别。';
COMMENT ON COLUMN freesia.sys_log_archive.start_at IS '入库起点，包含。';
COMMENT ON COLUMN freesia.sys_log_archive.end_at IS '入库终点，不包含。';
COMMENT ON COLUMN freesia.sys_log_archive.config_id IS '创建时目标。';
COMMENT ON COLUMN freesia.sys_log_archive.config_name IS '目标名称快照。';
COMMENT ON COLUMN freesia.sys_log_archive.actor_id IS '创建者，空为系统。';
COMMENT ON COLUMN freesia.sys_log_archive.username IS '账号快照。';
COMMENT ON COLUMN freesia.sys_log_archive.retry_actor IS '最近一次手动重试的操作者。';
COMMENT ON COLUMN freesia.sys_log_archive.started_at IS '最近一次实际开始执行的时间。';
COMMENT ON COLUMN freesia.sys_log_archive.retry_at IS '最近一次手动或自动重试提交时间。';
COMMENT ON COLUMN freesia.sys_log_archive.retry_count IS '已提交的手动和自动重试次数，不含租约接管。';
COMMENT ON COLUMN freesia.sys_log_archive.state IS '任务状态。';
COMMENT ON COLUMN freesia.sys_log_archive.expected IS '预计记录数。';
COMMENT ON COLUMN freesia.sys_log_archive.processed IS '已校验记录数。';
COMMENT ON COLUMN freesia.sys_log_archive.size_bytes IS '归档压缩字节数。';
COMMENT ON COLUMN freesia.sys_log_archive.created_at IS '创建时间。';
COMMENT ON COLUMN freesia.sys_log_archive.finished_at IS '完成时间。';
COMMENT ON COLUMN freesia.sys_log_archive.lease IS '处理令牌，阻止过期工作线程提交。';
COMMENT ON COLUMN freesia.sys_log_archive.lease_until IS '中断后重新接管的时间。';
COMMENT ON COLUMN freesia.sys_log_archive.failure IS '失败原因码，不保存异常文本。';
CREATE INDEX log_archive_created ON freesia.sys_log_archive(created_at DESC,id DESC);
CREATE INDEX log_archive_pending ON freesia.sys_log_archive(state,lease_until,created_at) WHERE state IN ('QUEUED','RUNNING');

CREATE TABLE freesia.sys_log_volume (
    object_id uuid PRIMARY KEY,
    archive_id uuid NOT NULL REFERENCES freesia.sys_log_archive(id),
    part integer NOT NULL CHECK (part>0),
    records integer NOT NULL CHECK (records>0),
    size_bytes bigint NOT NULL CHECK (size_bytes>0),
    sha256 text NOT NULL CHECK (length(sha256)=64),
    valid boolean NOT NULL DEFAULT true,
    UNIQUE(archive_id,part),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_log_volume.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_log_volume.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_log_volume IS '私有归档分卷，校验后登记。';
COMMENT ON COLUMN freesia.sys_log_volume.object_id IS '存储对象标识。';
COMMENT ON COLUMN freesia.sys_log_volume.archive_id IS '所属任务。';
COMMENT ON COLUMN freesia.sys_log_volume.part IS '分卷序号。';
COMMENT ON COLUMN freesia.sys_log_volume.records IS '日志条数。';
COMMENT ON COLUMN freesia.sys_log_volume.size_bytes IS '压缩字节数。';
COMMENT ON COLUMN freesia.sys_log_volume.sha256 IS '压缩文件摘要。';
COMMENT ON COLUMN freesia.sys_log_volume.valid IS '完整性可用状态。';

CREATE TABLE freesia.sys_log_coverage (
    kind text NOT NULL,
    log_id uuid NOT NULL,
    object_id uuid NOT NULL REFERENCES freesia.sys_log_volume(object_id),
    PRIMARY KEY(kind,log_id),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON COLUMN freesia.sys_log_coverage.creator_name IS '创建时的账号名快照；系统创建时为 System。';
COMMENT ON COLUMN freesia.sys_log_coverage.creator_id IS '创建人账号 ID；系统创建时为空。';
COMMENT ON TABLE freesia.sys_log_coverage IS '在线日志与已校验分卷的精确对应，清理在线行时一并移除。';
COMMENT ON COLUMN freesia.sys_log_coverage.kind IS '日志类别。';
COMMENT ON COLUMN freesia.sys_log_coverage.log_id IS '在线日志标识。';
COMMENT ON COLUMN freesia.sys_log_coverage.object_id IS '包含该记录的分卷。';
CREATE INDEX log_coverage_volume ON freesia.sys_log_coverage(object_id);
CREATE INDEX ix_login_log_retention ON freesia.sys_login_log(created_at,id);
CREATE INDEX ix_operation_log_retention ON freesia.sys_operation_log(created_at,id);
CREATE INDEX ix_api_log_retention ON freesia.sys_api_log(created_at,id);

-- 按稳定节点名补齐内置节点的英文名称。
UPDATE freesia.sys_menu m SET title_i18n = jsonb_build_object('en', localized.title)
FROM (VALUES
    ('AccessControl', 'Access control'),
    ('AccessControlEmailLogin', 'Change email code sign-in'),
    ('AccessControlPasswordLogin', 'Change password sign-in'),
    ('AccessControlRead', 'Query access control'),
    ('AccessControlRecovery', 'Change password recovery'),
    ('Account', 'Accounts'),
    ('AccountAssign', 'Assign roles'),
    ('AccountCreate', 'Create accounts'),
    ('AccountDelete', 'Delete accounts'),
    ('AccountDisable', 'Disable accounts'),
    ('AccountDisableEmailMfa', 'Disable email MFA'),
    ('AccountEnable', 'Enable accounts'),
    ('AccountManageSecurityEmail', 'Manage security email'),
    ('AccountRead', 'Query accounts'),
    ('AccountResetPassword', 'Reset password'),
    ('AccountResetTotp', 'Reset TOTP'),
    ('AccountTransfer', 'Transfer organizations'),
    ('AccountUpdate', 'Update accounts'),
    ('ApiLog', 'Access Logs'),
    ('ApiLogArchive', 'Archive access logs'),
    ('ApiLogQuery', 'Query access logs'),
    ('Config', 'Configuration'),
    ('Console', 'Console'),
    ('Dashboard', 'Dashboard'),
    ('EmailTemplate', 'Mail templates'),
    ('FileConfig', 'Storage settings'),
    ('FileConfigCreate', 'Create storage'),
    ('FileConfigDelete', 'Delete storage'),
    ('FileConfigEnable', 'Toggle storage'),
    ('FileConfigMaster', 'Change default storage'),
    ('FileConfigQuery', 'Query storage settings'),
    ('FileConfigTest', 'Test storage'),
    ('FileConfigUpdate', 'Edit storage'),
    ('FileDelete', 'Delete files'),
    ('FileDownload', 'Preview and download files'),
    ('FileManage', 'Files'),
    ('FilePublish', 'Change file visibility'),
    ('FileRead', 'Query files'),
    ('FileUpload', 'Upload files'),
    ('LogArchive', 'Archive records'),
    ('LogArchiveDownload', 'Download archives'),
    ('LogArchiveQuery', 'Query archive records'),
    ('LogArchiveRetry', 'Retry archiving'),
    ('LoginLog', 'Login Logs'),
    ('LoginLogArchive', 'Archive login logs'),
    ('LoginLogQuery', 'Query login logs'),
    ('LogManagement', 'Logs'),
    ('LogSettings', 'Log settings'),
    ('LogSettingsArchive', 'Change log archiving'),
    ('LogSettingsCleanup', 'Change automatic cleanup'),
    ('LogSettingsQuery', 'Query log settings'),
    ('LogSettingsRetention', 'Change log retention'),
    ('MailAccount', 'Mailbox settings'),
    ('MailAccountCreate', 'Create sending accounts'),
    ('MailAccountDelete', 'Delete sending accounts'),
    ('MailAccountEnable', 'Enable or disable sending accounts'),
    ('MailAccountQuery', 'Query sending accounts'),
    ('MailAccountTest', 'Test sending accounts'),
    ('MailAccountUpdate', 'Edit sending accounts'),
    ('MailGroup', 'Mailbox groups'),
    ('MailGroupCreate', 'Create sending groups'),
    ('MailGroupDelete', 'Delete sending groups'),
    ('MailGroupEnable', 'Enable or disable sending groups'),
    ('MailGroupQuery', 'Query sending groups'),
    ('MailGroupUpdate', 'Edit sending groups'),
    ('MailManagement', 'Mail management'),
    ('MailRecord', 'Send records'),
    ('MailRecordQuery', 'Query send records'),
    ('MailTemplateCreate', 'Create mail templates'),
    ('MailTemplateDelete', 'Delete mail templates'),
    ('MailTemplateEditor', 'Mail editor'),
    ('MailTemplateEnable', 'Enable or disable mail templates'),
    ('MailTemplateQuery', 'Query mail templates'),
    ('MailTemplateUpdate', 'Edit mail templates'),
    ('MenuCreate', 'Create menus'),
    ('MenuDelete', 'Delete menus'),
    ('MenuRead', 'Query menus'),
    ('Menus', 'Menus'),
    ('MenuUpdate', 'Update menus'),
    ('OperationLog', 'Operation Logs'),
    ('OperationLogArchive', 'Archive operation logs'),
    ('OperationLogQuery', 'Query operation logs'),
    ('Organization', 'Organization structure'),
    ('OrganizationCreate', 'Create organizations'),
    ('OrganizationDelete', 'Delete organizations'),
    ('OrganizationRead', 'Query organizations'),
    ('OrganizationUpdate', 'Update organizations'),
    ('Role', 'Roles'),
    ('RoleCreate', 'Create roles'),
    ('RoleDelete', 'Delete roles'),
    ('RolePermission', 'Configure role permissions'),
    ('RoleRead', 'Query roles'),
    ('RoleStatus', 'Enable or disable roles'),
    ('RoleUpdate', 'Update roles'),
    ('StorageManagement', 'Storage management'),
    ('System', 'System'),
    ('Verification', 'Verification settings'),
    ('VerificationRead', 'Query verification settings'),
    ('VerificationUpdate', 'Update verification settings')
) AS localized(name, title) WHERE m.name = localized.name;

CREATE TABLE freesia.sys_brand (
    scope_key text PRIMARY KEY DEFAULT 'global' CHECK (scope_key='global'),
    settings jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(settings)='object'),
    revision integer NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now(),
    creator_name varchar(50) NOT NULL DEFAULT 'System',
    creator_id uuid,
    CHECK (creator_name <> '' AND (creator_id IS NOT NULL OR creator_name = 'System'))
);
COMMENT ON TABLE freesia.sys_brand IS '全局品牌维护。';
COMMENT ON COLUMN freesia.sys_brand.scope_key IS '全局唯一。';
COMMENT ON COLUMN freesia.sys_brand.settings IS '公开展示的品牌配置及图片版本。';
COMMENT ON COLUMN freesia.sys_brand.revision IS '乐观锁版本。';
COMMENT ON COLUMN freesia.sys_brand.updated_at IS '最近修改时间。';
COMMENT ON COLUMN freesia.sys_brand.creator_name IS '创建人账号名称快照。';
COMMENT ON COLUMN freesia.sys_brand.creator_id IS '创建人账号 ID，系统初始化时为空。';
INSERT INTO freesia.sys_brand DEFAULT VALUES;

CREATE TABLE freesia.sys_brand_image (
    slot text PRIMARY KEY CHECK (slot IN ('logo','darkLogo','favicon','illustration','darkIllustration')),
    id uuid NOT NULL UNIQUE DEFAULT uuidv7(),
    content bytea NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 524288),
    created_at timestamptz NOT NULL DEFAULT now(),
    creator_name varchar(50) NOT NULL,
    creator_id uuid NOT NULL
);
COMMENT ON TABLE freesia.sys_brand_image IS '公开品牌图片，仅保存每个位置的当前版本。';
COMMENT ON COLUMN freesia.sys_brand_image.slot IS '品牌图片位置。';
COMMENT ON COLUMN freesia.sys_brand_image.id IS '图片版本标识。';
COMMENT ON COLUMN freesia.sys_brand_image.content IS '校验后的 PNG 内容。';
COMMENT ON COLUMN freesia.sys_brand_image.created_at IS '上传时间。';
COMMENT ON COLUMN freesia.sys_brand_image.creator_name IS '创建人账号名称快照。';
COMMENT ON COLUMN freesia.sys_brand_image.creator_id IS '创建人账号 ID，系统初始化时为空。';

INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,title_i18n,path,component,icon,sort)
SELECT id,'BrandSettings','menu','品牌维护',jsonb_build_object('en','Brand settings'),
    'brand-settings','/settings/brand-settings','ri:palette-line',4 FROM freesia.sys_menu WHERE name='Config';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,title_i18n,auth_mark,sort)
SELECT id,'BrandSettingsQuery','button','查询品牌配置',jsonb_build_object('en','Query brand settings'),
    'settings:brand:query',0 FROM freesia.sys_menu WHERE name='BrandSettings';
INSERT INTO freesia.sys_menu(parent_id,name,menu_type,title,title_i18n,auth_mark,sort)
SELECT id,'BrandSettingsUpdate','button','编辑品牌配置',jsonb_build_object('en','Edit brand settings'),
    'settings:brand:update',1 FROM freesia.sys_menu WHERE name='BrandSettings';

-- 所有菜单和按钮就绪后，统一授予内置超级管理员角色。
INSERT INTO freesia.sys_role_menu_permission(role_id, menu_id)
SELECT role.id, menu.id FROM freesia.sys_role role CROSS JOIN freesia.sys_menu menu
WHERE role.role_code='R_SUPER';
