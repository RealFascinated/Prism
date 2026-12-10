#!/usr/bin/env bash
# Runs the backend against the throwaway seed stack (docker/compose.seed.yml) on port 8081.
set -euo pipefail
cd "$(dirname "$0")/../backend"
SERVER_PORT=8081 \
	SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5433/prism \
	PRISM_CLICKHOUSE_URL=http://localhost:8124 \
	PRISM_PUBLIC_BASE_URL=http://localhost:3001 \
	./gradlew bootRun
