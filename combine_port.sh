#!/bin/bash
# Combine chunks into port/PortActivity.kt
mkdir -p port
cat port_chunks/chunk_*.txt > port/PortActivity.kt
echo "Combined $(wc -l < port/PortActivity.kt) lines, $(wc -c < port/PortActivity.kt) bytes"
