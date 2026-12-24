"""Run inside the temporary Mininet container. Only fixed test operations are accepted."""
import json
import sys
from custom_topo import create_network


def respond(value):
    print("RESULT " + json.dumps(value), flush=True)


def main():
    net = create_network()
    try:
        net.build()
        net.start()
        if not net.waitConnected(timeout=30):
            raise RuntimeError("OpenFlow connection timed out")
        for host in net.hosts:
            host.cmd("sysctl -qw net.ipv4.neigh.%s-eth0.mcast_solicit=12" % host.name)
        respond("ready")
        for line in sys.stdin:
            op = line.strip()
            if op == "discover":
                # Each host must talk before hostprovider can learn it. No static ARP entries.
                for host in net.hosts:
                    host.cmd("ping -c 1 -W 1 10.0.0.254 >/dev/null 2>&1 &")
                respond("sent")
            elif op in ("h1-h2", "h2-h1", "h3-h1"):
                src, dst = op.split("-")
                respond(net[src].cmd("ping -c 3 -W 12 -i 1 " + net[dst].IP()))
            elif op == "counters":
                respond({sw.name: sw.cmd("ovs-ofctl -O OpenFlow13 dump-flows " + sw.name)
                         for sw in net.switches})
            elif op == "bridge-down":
                net.configLinkStatus("s14", "s15", "down")
                respond("down")
            elif op == "stop":
                break
            else:
                raise RuntimeError("Unknown operation")
    finally:
        net.stop()


if __name__ == "__main__":
    main()
