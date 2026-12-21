# SmsForwarder 短信全量转发器

Android 系统级短信转发 App。手机收到的**所有**短信（含验证码）实时转发到指定手机号。
首发适配：中兴畅行60（ZTE 7552N / Android 13 / MyOS13，需 root）。

## 核心特性

- **杀不死**：priv-app + `persistent` 属性（Magisk 模块 systemless 挂载），开机自启、被杀自动重启、任务管理器无法清除
- **验证码必达**：双保险接收（广播优先级 999 + ContentObserver 监听短信库）+ 发送回执确认 + 失败指数退避重试（1m→2m→4m…共 12 次）+ SQLite 持久化队列 + 重启补发
- **全量转发**：所有短信一律转发，带来源号码和时间戳，去重防重复，超长自动分片
- **可控清除**：App 内按钮 root `force-stop` 彻底停止，重新打开恢复

## 架构

```
com.dx.smsforwarder/
├── MainActivity      UI：配置目标号码/开关/测试发送/清除进程/状态展示
├── SmsReceiver       保险1：系统短信广播（priority 999），入队去重
├── SmsObserver       保险2：监听 content://sms/inbox，广播丢失也能捞到
├── Db                SQLite 队列：去重索引 (address,body,date,target)、状态机 pending→sending→sent/failed
├── Sender            发送器：串行发送、sentIntent 回执、退避重试、AlarmManager 兜底
├── SentReceiver      回执处理：成功计数（分片）/失败重试
├── RetryReceiver     闹钟兜底触发重试
├── ForwardService    前台服务：注册 Observer、周期恢复卡死消息
└── BootReceiver      开机自启 + 补发
```

## 环境搭建（新人 5 分钟）

依赖：JDK 17（推荐 Eclipse Temurin，开源免费）、Android SDK cmdline-tools。

```bash
# 1. 安装 JDK17（Windows 下载 zip 解压即可）
#    https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse

# 2. 下载 Android cmdline-tools
#    https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip
#    解压后整理为 <sdk>/cmdline-tools/latest/{bin,lib,...}

# 3. 安装 SDK 组件
export JAVA_HOME=<jdk17路径>
sdkmanager --sdk_root=<sdk路径> "platforms;android-33" "build-tools;33.0.2" "platform-tools"

# 4. 本机写 local.properties（不提交）：
#    sdk.dir=<sdk路径>   （Windows 路径用正斜杠并转义冒号，如 C\:/Users/xxx/sdk）
```

国内网络：Gradle 走腾讯镜像下载（https://mirrors.cloud.tencent.com/gradle/），
Maven 依赖走阿里云镜像（已在 `settings.gradle` 配好）。

## 编译

```bash
export JAVA_HOME=<jdk17路径>
export ANDROID_HOME=<sdk路径>
gradle assembleDebug        # 产出 app/build/outputs/apk/debug/app-debug.apk
```

零第三方依赖，纯 framework API，编译约 1 分钟。

## 安装部署（root 手机）

见 `dist/安装说明.md`。一键：

```powershell
cd dist
powershell -ExecutionPolicy Bypass -File install.ps1
```

流程：adb 安装 → pm grant 四项权限 → root 写入 `/data/adb/modules/smsforwarder_privapp`
（priv-app + persistent + 权限白名单）→ Doze 白名单 → 重启生效。
卸载：`su -c 'rm -rf /data/adb/modules/smsforwarder_privapp'` 后重启，零残留。

## 协作规范

### 分支模型
- `main`：可发布状态，禁止直接 push，一律走 PR
- `feature/<名称>`：功能开发，如 `feature/multi-target-ui`
- `fix/<名称>`：缺陷修复

### 提交信息（Conventional Commits）
```
feat: 支持多目标号码独立开关
fix: 修复分片短信回执计数错误
docs: 补充安装说明
```

### 合并流程
1. 从 `main` 拉分支开发
2. 自测通过（至少：编译成功 + 真机收发一条验证码验证）
3. 发 PR，说明改动点与测试情况，另一人 review 后合并
4. 发布版本：改 `app/build.gradle` 的 `versionCode`(+1) 与 `versionName`，PR 合并后由管理员打 tag（`v1.x`）

### 版本适配注意
- 当前 targetSdk 33 / minSdk 26；升级 targetSdk 需评估短信权限与前台服务限制变化
- `SmsManager.getMessagesFromIntent` 在 SDK 33 不可用，统一用 `Telephony.Sms.Intents.getMessagesFromIntent`（返回数组）
- sentIntent 必须 `FLAG_MUTABLE`（Android 12+ 系统要求，用于回执）

### 已知限制
- 转发走短信费，收多少发多少
- 长短信广播/收件箱两条路径可能产生两份转发（去重索引兜底同源同目标）
- debug 签名不影响 priv-app 运行（所需权限均为运行时权限）
