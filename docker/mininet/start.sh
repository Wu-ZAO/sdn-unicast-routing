#!/bin/bash

set -e

mkdir -p /run/openvswitch
mkdir -p /var/log/openvswitch
mkdir -p /var/lib/openvswitch

if [ ! -f /etc/openvswitch/conf.db ]; then
    ovsdb-tool create \
        /etc/openvswitch/conf.db \
        /usr/share/openvswitch/vswitch.ovsschema
fi

if ! pgrep -x ovsdb-server >/dev/null; then
    ovsdb-server \
        --remote=punix:/run/openvswitch/db.sock \
        --remote=db:Open_vSwitch,Open_vSwitch,manager_options \
        --pidfile \
        --detach \
        --log-file
fi

ovs-vsctl --no-wait init

if ! pgrep -x ovs-vswitchd >/dev/null; then
    ovs-vswitchd \
        --pidfile \
        --detach \
        --log-file
fi

echo
echo "======================================"
echo " SDN Docker Lab"
echo " Ubuntu 22.04"
echo " Open vSwitch"
echo " Mininet"
echo "======================================"
echo

ovs-vswitchd --version
mn --version

echo
echo "OVS status:"
ovs-vsctl show

echo
exec /bin/bash