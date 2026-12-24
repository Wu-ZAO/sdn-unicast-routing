# 基于 Spring Boot 和 ONOS 的 SDN 单播转发系统

我想通过一次 ping 弄清楚两个问题。第一，h1 只知道 h2 的 IP 地址，怎样才能拿到它的 MAC 地址？第二，网络里有好几条路，怎样证明报文走了指定的那条路？

实验中，我把这两个问题分开验证。先观察 ARP 请求和应答，确认 h1 拿到了正确的 MAC 地址。再把路径上的每一条流表和交换机的计数器对应起来，看请求和回复实际经过了哪些端口。

## 运行项目

需要 JDK 17、Maven 3.9、Python 3 和运行 Linux 容器的 Docker Desktop。在 IDEA 中打开根目录的 `pom.xml` 即可查看两个 Java 模块。

在项目根目录打开 PowerShell，执行以下命令。

```powershell
mvn verify
python -B scripts/verify.py
```

第一条命令执行 Java 测试，生成应用平面的 JAR 和 ONOS 插件的 OAR。第二条命令启动一套独立的实验环境，验证主机发现、ARP 代答、流表安装和断链后的路径重算。看到 `PASS` 并正常退出后，在 `target/verification/result.json` 中查看结果。临时容器和网络会随脚本退出而清理。

如果本机缺少实验镜像，先在项目根目录执行下面两条命令。镜像已经存在时可以跳过。

```powershell
docker pull onosproject/onos:2.7.0
docker build -t sdn-lab:latest ./docker/mininet
```

## 网络怎么搭

数据平面包含 18 台 Open vSwitch 交换机、24 条交换机间链路和 3 台主机。每条交换机间链路在 ONOS 中有两个方向，所以网络稳定后能看到 48 条有向链路。

```mermaid
flowchart TB
    h3(["h3 · 10.0.0.3"]) --- s1 --- s2
    s2 --- s3 --- s5 --- s7 --- s9 --- s11
    s2 --- s4 --- s6 --- s8 --- s10 --- s12
    s3 --- s4
    s5 --- s6
    s7 --- s8
    s9 --- s10
    s11 --- s13 --- s17
    s11 --- s14 --- s17
    s12 --- s15 --- s18
    s12 --- s16 --- s18
    s14 --- s15
    s17 --- h2(["h2 · 10.0.0.2"])
    s18 --- h1(["h1 · 10.0.0.1"])
    classDef host fill:#e7f6ee,stroke:#32825e,color:#164d35
    classDef path fill:#e4efff,stroke:#2963ae,color:#133c74
    class h1,h2,h3 host
    class s18,s15,s14,s17 path
```

我选择 s14 和 s15 之间的链路来做断链实验。它连通了左右两侧的交换机，正常时 h1 到 h2 只需经过 4 台交换机。断开这条链路后，两台主机仍可以经由上方的网络通信，便于比较两次选路结果。

| 模块 | 代码位置 | 主要任务 |
| --- | --- | --- |
| 应用平面 | `application/` | Spring Boot 读取拓扑，按跳数选路，生成并核验双向流表 |
| 控制平面 | `onos-plugin/` | ONOS 通过 OpenFlow 1.3 管理交换机，插件负责上报 ARP 请求和发送应答 |
| 数据平面 | `mininet/` | Mininet 创建主机和链路，Open vSwitch 根据流表转发报文 |
| 实验环境 | `docker/mininet/`、`scripts/verify.py` | 构建镜像、启动实验、收集计数器和检查结果 |

## 第一次 ping 经过哪些步骤

以 h1 访问 h2 为例。实验开始时先让三台主机各发送一次探测报文，让 ONOS 学习它们的 MAC、IP 和接入端口。主机没有预设静态 ARP 表，ONOS 的 fwd 和 proxyarp 应用均未启用。

1. **h1 查询 h2 的 MAC 地址。** h1 发出 ARP 请求，s18 通过 Packet-In 将报文送到 ONOS。插件提取交换机 ID、入端口、源 IP、源 MAC 和目标 IP，调用 `POST /api/report/arp`。
2. **应用确定起点和终点。** 应用从 ONOS 获取设备、链路和主机信息。它核对 h1 是否接在 s18 的 3 号端口，再根据目标 IP 找到接在 s17 的 h2。
3. **用 BFS 找路径。** 这次实验把每条交换机间链路都记作一跳，所以可以按层搜索。路径规划只考虑在线交换机和双向端口能对应的链路。得到的路径为 `h1 → s18 → s15 → s14 → s17 → h2`。
4. **安装正反两个方向的规则。** 每条规则同时匹配入端口和目的 MAC。应用向 ONOS 下发后，再读取流表，确认规则状态为 `ADDED`，并逐条核对输出端口。
5. **应答 ARP，开始转发。** 规则确认完成后，应用返回 `ARP_REPLY` 指令。插件构造 ARP 应答，从 h1 的接入端口发回。h1 学到 h2 的 MAC 地址后，ICMP 请求和回复就能按流表转发。

### 为什么要下发 8 条规则

h1 发出的 Echo Request 需要走到 h2，h2 返回的 Echo Reply 也需要走回 h1。路径上有 4 台交换机，每台需要 2 条规则，所以共需 8 条。

| 交换机 | 去程，目的 MAC 末字节为 02 | 回程，目的 MAC 末字节为 01 |
| --- | --- | --- |
| s18 | 3 → 1 | 1 → 3 |
| s15 | 2 → 3 | 3 → 2 |
| s14 | 3 → 2 | 2 → 3 |
| s17 | 2 → 3 | 3 → 2 |

表中的数字表示当前交换机的入端口和出端口。比如 s15 从 2 号端口收到目的 MAC 为 `00:00:00:00:00:02` 的报文，就从 3 号端口转给 s14。回程匹配 h1 的 MAC，端口方向随之交换。

## 怎样验证结果

我先用 ping 检查连通性，再把 ONOS 返回的流表 ID 与 OVS 的 cookie 转成相同进制，逐条检查 `n_packets`。这样可以知道哪些规则真正转发过报文。

| 实验 | 实测结果 |
| --- | --- |
| h1 → h2、h2 → h1、h3 → h1 | 每组发送 3 个报文，收到 3 个回复 |
| 检查 h1 与 h2 之间的 8 条规则 | 8 条规则的 OVS 计数器均大于 0 |
| 再次下发相同路径 | 复用 8 条，新增 0 条 |
| 删除其中 1 条后重新下发 | 补发 1 条，复用 7 条 |
| 断开 s14 与 s15 的链路并手动重新下发 | 路径变为 `s18 → s15 → s12 → s10 → s9 → s11 → s13 → s17`，h1 再次 ping h2，3 发 3 收 |

### 手动复现实验

在项目根目录执行 `python -B scripts/verify.py --interactive`。出现 `sdn>` 后，先预览路径，查看转发规则，再发起第一次 ping。

```text
preview 10.0.0.1 10.0.0.2
flows
h1-h2
flows
apply 10.0.0.1 10.0.0.2
```

第一次 `flows` 应该返回空列表。第二次能看到 8 条规则。此时执行 `apply`，返回的 `written` 应为 0，`reused` 为 8。

接下来输入 `bridge-down`，用 `topology` 查看链路状态。等 ACTIVE 有向链路数从 48 降到 46 后，再执行以下命令。

```text
preview 10.0.0.1 10.0.0.2
apply 10.0.0.1 10.0.0.2
h1-h2
exit
```

这一步验证的是**手动重算路径**。应用每 5 秒刷新一次拓扑，刷新本身不会改写流表。主机仍有 ARP 缓存时，下一次 ping 也可能不会再次触发 ARP 请求。

## 应用接口

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| GET | `/api/status` | 检查最近一次刷新时间、拓扑快照和错误信息 |
| GET | `/api/topology` | 实时获取设备、链路和主机 |
| POST | `/api/paths/preview` | 预览每跳端口和规则，不写入交换机 |
| POST | `/api/paths/apply` | 根据当前拓扑重新计算并安装规则 |
| POST | `/api/report/arp` | 接收 ONOS 插件上报的 ARP 请求 |
| GET | `/api/flows` | 查看本应用管理的规则 |
| DELETE | `/api/flows/{device}/{id}` | 核实规则归属后按设备和流表 ID 删除 |

路径预览和下发使用相同的请求体。主机可以用 IP 地址、MAC 地址或 ONOS 主机 ID 指定。

```json
{
  "source": "10.0.0.1",
  "destination": "10.0.0.2"
}
```

## 连接单独运行的 ONOS

实验脚本会自动配置应用和插件。若使用已有控制器，可运行 `java -jar application/target/sdn-application-1.0.0.jar` 启动应用。手动选路只需要 ONOS 的 REST 接口。要让 ARP 请求触发选路，还需在控制器中安装并激活 `onos-plugin/target/arp-bridge-1.0.0.oar`，并确保插件能够访问应用。

| 环境变量 | 作用 |
| --- | --- |
| `ONOS_URL` | 控制器 REST 根地址，默认 `http://127.0.0.1:8181/onos/v1` |
| `ONOS_USERNAME`、`ONOS_PASSWORD` | ONOS 认证信息 |
| `SDN_BIND`、`SDN_PORT` | 应用监听地址与端口，默认 `127.0.0.1:5000` |
| `SDN_ARP_URL` | 在 ONOS 进程中设置插件回调地址，Docker Desktop 默认使用 `http://host.docker.internal:5000/api/report/arp` |
| `SDN_TOKEN` | 跨主机监听时必须设置。插件和应用使用相同的令牌，API 请求通过 `X-SDN-Token` 传递 |
| `SDN_CONTROLLER` | Mininet 连接的控制器主机名或 IP，OpenFlow 端口为 6653 |
| `SDN_REFRESH_MS` | 后台读取拓扑的间隔，默认 5000 毫秒 |

当前实验面向同一二层网络内的 IPv4 单播，每台主机只有一个接入点，报文不带 VLAN 标签。BFS 只比较跳数。未知主机、接入位置不匹配或流表确认失败时，应用不会指示插件代答。规则为永久规则，切换路径后应检查旧路径上不再使用的规则，按设备和 ID 清理。
