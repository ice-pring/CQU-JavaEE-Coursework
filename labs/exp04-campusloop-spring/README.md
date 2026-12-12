# CampusLoop 实验四

校园二手交易应用。后端为Spring Boot REST API，前端为独立构建的Vue应用。实验三的商品、权限和事务规则作为迁移基线。

## 启动演示

需要JDK 17、Maven 3.9和Node.js 22.12以上。在项目根目录构建并启动后端。

```powershell
mvn -f backend/pom.xml package
java -jar .\backend\target\campusloop-api-0.1.0.jar --campusloop.demo=true
```

本机如果尚未将Maven加入PATH，使用实验三已准备的Maven执行同一构建命令。

```powershell
& '..\CampusLoopWeb\.tools\apache-maven-3.9.16\bin\mvn.cmd' -f backend/pom.xml package
```

修改后端并重新打包前，先在运行JAR的终端按`Ctrl+C`停止服务。

在另一个终端运行前端。

```powershell
cd frontend
npm.cmd ci
npm.cmd run dev
```

打开 `http://127.0.0.1:5314`。Vite将`/api`转发到后端`8084`端口。第一次启动会初始化实验四自己的演示数据库。演示口令为`Demo123!`，也可从页面快捷入口登录。

| 入口 | 账号 | 可演示内容 |
| --- | --- | --- |
| 校园用户 | `20240001`、`20240002`、`20240003` | 集市、发布、私聊、个人主页、自提核码及快递履约 |
| 工作账号 | `review` | 待审核商品与图集，审核通过或退回 |
| 工作账号 | `admin` | 校园准入名单、在线总人数及审核入口 |

### 演示交易信用

快捷登录苏晴，在集市打开「可调节桌面台灯」并点击卖家头像，或直接访问 `http://127.0.0.1:5314/members/4`。陈鹿主页的「交易信用」展示买入和卖出各3笔成交，以及两种不同原因的取消记录。展开「查看统计依据」可查看成色反馈、交接准时和取消统计。演示模式会自动补齐这些样例，已有演示库升级时也会补录一次。

## 校内自提与手机体验

卖家接单后，买家在订单页出示交接二维码或同一个6位数字字母码。默认动态码每90秒换一次，买家也可切换静态码，在交接前持续使用。切换类型和主动换码会更换凭据。卖家在本单内通过扫码、拍照识别或手输核验，成功后买家确认收货。快递订单通过收寄地址与运单履约。

同一局域网试用时可用 `npm.cmd exec -- vite --host 0.0.0.0 --strictPort` 启动前端，在手机浏览器访问电脑的局域网IP及5314端口。浏览器里的实时摄像头扫描依赖受信任的HTTPS环境。普通局域网HTTP下仍可拍照或选图识别，也可手输6位码。二维码在浏览器本地生成与识别。[摄像头安全上下文说明](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/getUserMedia)

## 在线状态口径

页面每10秒向服务端发送在线心跳。标签页离开时尝试发出关闭通知，关闭信号丢失时以最后一次收到的心跳为准，35秒后视为离线。校园用户的消息会话和个人主页每5秒刷新对方状态。多个标签页及设备按账号去重，管理工作台展示在线总人数。在线和来访时间保存在当前应用进程。

## 验证与部署边界

- `mvn -f backend/pom.xml test`启动独立端口和隔离数据库，验证真实HTTP请求、权限、发布审核、并发下单与履约。在线统计边界使用可控时钟验证。
- 前端运行`npm run build`生成`frontend/dist`。部署时静态服务器提供页面，将`/api`反向代理给Spring Boot，并把前端路由交回`index.html`。
- 运行数据默认在工作目录的`.runtime/demo`或`.runtime/data`。`--campusloop.data-root=目录`可配置根路径，`--campusloop.demo=true`启用演示。
- Spring Security会话集成使用HttpOnly Cookie和写请求CSRF校验，登录时轮换会话。商品的详情及图片共享按身份计算的可见性规则。参见[Spring Security会话管理](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/session-management.html)和[CSRF说明](https://docs.spring.io/spring-security/reference/6.5/servlet/exploits/csrf.html)。
- 后续迁移范围与验收顺序见`PLAN.md`。

消息中的扁平表情使用 Mozilla 的 Twemoji 彩色字体。图形由 Twitter, Inc. 及 Twemoji 贡献者提供，采用 CC BY 4.0 许可。本项目将字体转换为 WOFF 后在本地提供，许可见 `licenses/Twemoji-Mozilla-License.md`。[字体来源](https://github.com/mozilla/gecko-dev/blob/bcb0701db5c25bec5cf82b12586f6ff6660ff535/browser/fonts/TwemojiMozilla.ttf)
