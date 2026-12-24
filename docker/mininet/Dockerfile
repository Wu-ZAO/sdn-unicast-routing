FROM ubuntu:22.04

ENV DEBIAN_FRONTEND=noninteractive

RUN apt-get update && \
    apt-get install -y \
    openvswitch-switch \
    openvswitch-common \
    mininet \
    iproute2 \
    iputils-ping \
    iperf \
    tcpdump \
    net-tools \
    kmod \
    vim \
    python3 \
    python3-pip \
    git && \
    rm -rf /var/lib/apt/lists/*

RUN mkdir -p /run/openvswitch \
    /var/log/openvswitch \
    /var/lib/openvswitch

COPY start.sh /start.sh
RUN sed -i 's/\r$//' /start.sh && chmod +x /start.sh

WORKDIR /root/sdn-lab

ENTRYPOINT ["/start.sh"]