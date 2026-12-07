#!/bin/sh
# Reloads nginx every 6 hours so renewed certificates are picked up without downtime.
( while :; do sleep 21600; nginx -s reload; done ) &
