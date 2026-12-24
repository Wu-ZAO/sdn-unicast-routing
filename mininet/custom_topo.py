import os
import socket
from mininet.topo import Topo
from mininet.net import Mininet
from mininet.node import RemoteController, OVSKernelSwitch
from mininet.cli import CLI
from mininet.log import setLogLevel
from functools import partial

class MyCustomTopo( Topo ):
    "18 台交换机、3 台主机，s14 与 s15 之间提供跨区直连链路。"

    def build( self ):
        "按固定顺序创建链路，让交换机端口编号可复现。"

        # 1. 添加交换机 (Add switches) - Total 18 switches
        switches = {}
        for i in range(1, 19):
            switches[f's{i}'] = self.addSwitch(f's{i}')

        # 2. 添加主机 (Add hosts)
        h1 = self.addHost( 'h1', ip='10.0.0.1' )
        h2 = self.addHost( 'h2', ip='10.0.0.2' )
        h3 = self.addHost( 'h3', ip='10.0.0.3' )

        # 3. 构建拓扑结构 (Build Topology)

        # --- 头部 (Head) ---
        # h3 -> s1 -> s2
        self.addLink( h3, switches['s1'] )
        self.addLink( switches['s1'], switches['s2'] )

        # --- 梯形主体 (Ladder Body) ---
        # s2 分流到 s3(左) 和 s4(右)
        self.addLink( switches['s2'], switches['s3'] )
        self.addLink( switches['s2'], switches['s4'] )

        # 梯形横向链路 (Horizontal rungs)
        ladder_pairs = [(3,4), (5,6), (7,8), (9,10)]
        for l, r in ladder_pairs:
            self.addLink( switches[f's{l}'], switches[f's{r}'] )

        # 梯形纵向链路 (Vertical rails)
        # s3->s5->s7->s9 (左侧)
        self.addLink( switches['s3'], switches['s5'] )
        self.addLink( switches['s5'], switches['s7'] )
        self.addLink( switches['s7'], switches['s9'] )

        # s4->s6->s8->s10 (右侧)
        self.addLink( switches['s4'], switches['s6'] )
        self.addLink( switches['s6'], switches['s8'] )
        self.addLink( switches['s8'], switches['s10'] )

        # --- 连接主体到腿部 ---
        self.addLink( switches['s9'], switches['s11'] )  # 左侧连接
        self.addLink( switches['s10'], switches['s12'] ) # 右侧连接

        # --- 左腿 (Left Leg - Diamond) ---
        # s11(顶) -> s13(左), s14(右) -> s17(底)
        self.addLink( switches['s11'], switches['s13'] )
        self.addLink( switches['s11'], switches['s14'] )
        self.addLink( switches['s13'], switches['s17'] )
        self.addLink( switches['s14'], switches['s17'] )
        # 连接主机 h2
        self.addLink( h2, switches['s17'] )

        # --- 右腿 (Right Leg - Diamond) ---
        # s12(顶) -> s15(左), s16(右) -> s18(底)
        self.addLink( switches['s12'], switches['s15'] )
        self.addLink( switches['s12'], switches['s16'] )
        self.addLink( switches['s15'], switches['s18'] )
        self.addLink( switches['s16'], switches['s18'] )
        # 连接主机 h1
        self.addLink( h1, switches['s18'] )

        # --- 桥接 (Bridge) ---
        # 连接两腿内侧的交换机 (s14 和 s15)
        self.addLink( switches['s14'], switches['s15'] )

def create_network():
    # 构建拓扑
    topo = MyCustomTopo()

    # 使用 OpenFlow 1.3 协议
    switch = partial( OVSKernelSwitch, protocols='OpenFlow13' )

    # 初始化 Mininet
    # build=False: 让我们手动添加控制器后再构建
    # autoSetMacs=True: 对应 --mac 参数，设置简单的 MAC 地址
    net = Mininet( topo=topo,
                   build=False,
                   controller=None,
                   ipBase='10.0.0.0/8',
                   autoSetMacs=True,
                   autoStaticArp=False,
                   switch=switch )

    # 容器中使用 Docker DNS 解析控制器名，本机可直接连接回环地址。
    address = socket.gethostbyname(os.getenv('SDN_CONTROLLER', '127.0.0.1'))
    net.addController('c0', controller=RemoteController, ip=address, port=6653)
    return net


def run():
    net = create_network()
    try:
        net.build()
        net.start()
        print("*** Topology is up, press Ctrl-D to exit")
        CLI(net)
    finally:
        net.stop()

if __name__ == '__main__':
    setLogLevel( 'info' )
    run()
