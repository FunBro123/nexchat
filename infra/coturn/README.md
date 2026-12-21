# NEXCHAT TURN deployment (administrator handoff)

This directory contains a coturn container configuration. It does not create or pay for a server.

## Required infrastructure

A server administrator must provide a host with a public IPv4 address and unrestricted inbound/outbound UDP. The host firewall and provider firewall must allow:
- UDP 3478 (TURN listener)
- UDP 49160-49200 (media relay range)

The server must have a stable public IPv4 address. Configure `TURN_PUBLIC_IP` as that address, `TURN_REALM` as the service domain, and generate a long random `TURN_REST_SECRET`. Keep that secret private; never place it in the Android app, browser code, GitHub repository, or user chat.

The container uses TURN REST credentials (HMAC-SHA1) with a short expiry. The Layero API must receive the exact same secret in its `NEXCHAT_TURN_REST_SECRET` environment variable. Configure the API with `NEXCHAT_TURN_URLS=turn:<public-ip>:3478?transport=udp`. Add a TCP URL only if TCP listener support is separately configured and tested.

## Safety and verification

Do not expose coturn's admin CLI. Do not publish the REST secret. Confirm that the chosen host's terms allow TURN relay traffic and that its free quota is sufficient before deployment. A free-tier label does not guarantee permanent free service or adequate bandwidth.

This compose file is a starting configuration, not a production security certification. An adult infrastructure administrator should review the host firewall, abuse controls, quotas, monitoring, and current coturn image before deployment.
