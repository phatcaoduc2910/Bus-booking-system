"""Verify the isolated two-backend Compose stack using only Python's stdlib.

Initialize secrets: python scripts/test-distributed-rate-limit.py --init-env
Run assertions:    python scripts/test-distributed-rate-limit.py
"""

import argparse
import base64
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
import secrets
import subprocess
import time
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener


ROOT = Path(__file__).resolve().parents[1]
ENV_FILE = ROOT / ".env.ratelimit"
COMPOSE_FILE = ROOT / "compose.ratelimit.yaml"
PREFIX = "bb:ratelimit:/api/auth/login:"
BASE_URL = "http://127.0.0.1:8087"
WINDOW_SECONDS = 10
BODY = json.dumps({
    "email": "distributed-ratelimit-test@example.com",
    "password": "Password123",
}).encode()


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def compose(*args):
    result = subprocess.run(
        ["docker", "compose", "--env-file", str(ENV_FILE),
         "-f", str(COMPOSE_FILE), *args],
        cwd=ROOT, text=True, capture_output=True, timeout=45,
    )
    if result.returncode:
        raise RuntimeError(result.stderr.strip() or result.stdout.strip())
    return result.stdout.strip()


def redis(*args):
    return compose("exec", "-T", "redis", "redis-cli", "--raw", *args)


def initialize_env():
    values = {
        "RATELIMIT_DB_PASSWORD": secrets.token_urlsafe(24),
        "RATELIMIT_JWT_SECRET": base64.b64encode(secrets.token_bytes(32)).decode(),
        "RATELIMIT_EMAIL_OTP_SECRET": base64.b64encode(secrets.token_bytes(32)).decode(),
    }
    try:
        with ENV_FILE.open("x", encoding="ascii") as output:
            output.write("# Generated local test credentials; excluded by .gitignore.\n")
            for name, value in values.items():
                output.write(f"{name}={value}\n")
        print("Created .env.ratelimit with independent local test secrets.")
    except FileExistsError:
        print("Kept the existing .env.ratelimit unchanged.")


def host_request(index=0):
    request = Request(
        BASE_URL + "/api/auth/login", data=BODY, method="POST",
        headers={
            "Content-Type": "application/json",
            "X-Forwarded-For": f"203.0.113.{index + 1}",
            "X-Real-IP": f"198.51.100.{index + 1}",
            "Forwarded": f"for=203.0.113.{index + 1}",
        },
    )
    try:
        response = build_opener(ProxyHandler({})).open(request, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        return (
            response.code,
            {name.lower(): value for name, value in response.headers.items()},
            json.loads(response.read()),
        )


def container_request(service):
    raw = compose(
        "exec", "-T", service, "curl", "--silent", "--show-error",
        "--max-time", "15", "--include", "http://nginx/api/auth/login",
        "--header", "Content-Type: application/json", "--data", BODY.decode(),
    )
    headers_text, body = raw.split("\n\n", 1)
    lines = headers_text.splitlines()
    headers = {
        name.lower(): value.strip()
        for name, value in (line.split(":", 1) for line in lines[1:] if ":" in line)
    }
    return int(lines[0].split()[1]), headers, json.loads(body)


def validate_response(response):
    status, headers, body = response
    require("x-test-upstream" in headers, "Missing Nginx upstream evidence")
    require(status in (401, 429), f"Unexpected HTTP status: {status}: {body}")
    if status == 429:
        require(body.get("error") == "RATE_LIMITED", f"Unexpected error: {body}")
        require(1 <= int(headers.get("retry-after", "0")) <= WINDOW_SECONDS,
                "Retry-After must match the remaining Redis window")


def login_keys():
    return [key for key in redis("--scan", "--pattern", PREFIX + "*").splitlines() if key]


def wait_for_expiry():
    deadline = time.monotonic() + WINDOW_SECONDS + 5
    while login_keys():
        require(time.monotonic() < deadline, "Login keys did not expire on Redis")
        time.sleep(0.25)


def backend_upstream(service):
    container_id = compose("ps", "--quiet", service)
    require(bool(container_id), f"{service} is not running")
    result = subprocess.run(
        ["docker", "inspect", "--format",
         "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", container_id],
        text=True, capture_output=True, check=True, timeout=15,
    )
    return result.stdout.strip() + ":8085"


def verify_stack():
    require(ENV_FILE.exists(), "Initialize .env.ratelimit with --init-env first")
    require(redis("PING") == "PONG", "Redis must be reachable")
    expected_upstreams = {backend_upstream("backend1"), backend_upstream("backend2")}
    require(len(expected_upstreams) == 2, "Two distinct backend containers are required")
    for service in ("backend1", "backend2"):
        settings = compose("exec", "-T", service, "printenv", "REDIS_HOST",
                           "REDIS_PORT", "SPRING_DATA_REDIS_DATABASE")
        require(settings.splitlines() == ["redis", "6379", "0"],
                f"{service} must use the shared Redis database")

    print("PASS: two distinct backends use redis:6379/database 0", flush=True)
    wait_for_expiry()
    sequential = [host_request(index) for index in range(4)]
    for response in sequential:
        validate_response(response)
    statuses = [response[0] for response in sequential]
    require(statuses == [401, 401, 429, 429], f"Quota is not shared: {statuses}")
    require({response[1]["x-test-upstream"] for response in sequential[:2]}
            == expected_upstreams, "The first two requests must reach both backends")
    require({response[1]["x-test-upstream"] for response in sequential[2:]}
            == expected_upstreams, "Both backends must enforce the exhausted quota")

    keys = login_keys()
    require(len(keys) == 1, f"Forged headers created separate counters: {keys}")
    require(not keys[0].endswith(":172.30.250.10"), "Limiter is using Nginx's IP")
    require(redis("GET", keys[0]) == "2", "Blocked requests must not increment the counter")
    require(0 < int(redis("PTTL", keys[0])) <= WINDOW_SECONDS * 1000,
            "Counter must have a bounded Redis TTL")
    print("PASS: 401, 401, 429, 429 across both backends; spoofed IP headers ignored",
          flush=True)

    clients = {}
    for service in ("backend1", "backend2"):
        responses = [container_request(service) for _ in range(3)]
        for response in responses:
            validate_response(response)
        clients[service] = [response[0] for response in responses]
        require(clients[service] == [401, 401, 429],
                f"Client IP isolation failed for {service}: {clients[service]}")
    print("PASS: two additional real client IPs each have an independent quota", flush=True)

    wait_for_expiry()
    with ThreadPoolExecutor(max_workers=8) as executor:
        concurrent = list(executor.map(host_request, range(20)))
    for response in concurrent:
        validate_response(response)
    counts = Counter(response[0] for response in concurrent)
    require(counts == {401: 2, 429: 18}, f"Concurrent quota exceeded: {dict(counts)}")
    require({response[1]["x-test-upstream"] for response in concurrent}
            == expected_upstreams, "Concurrent requests must use both backends")
    print("PASS: 20 concurrent requests -> 2 allowed (401), 18 blocked (429)", flush=True)

    wait_for_expiry()
    after_expiry = host_request()
    validate_response(after_expiry)
    require(after_expiry[0] == 401, "Quota must recover after Redis TTL expires")
    print("PASS: login reaches authentication again after TTL expiry", flush=True)

    report = {
        "result": "PASS",
        "scope": "Local Docker Compose functional test; excluded from Kaggle benchmarks",
        "redis": "redis:6379/0",
        "quota": 2,
        "window_seconds": WINDOW_SECONDS,
        "backends": sorted(expected_upstreams),
        "sequential": [
            {"status": status, "upstream": headers["x-test-upstream"],
             "retry_after": headers.get("retry-after")}
            for status, headers, _ in sequential
        ],
        "independent_clients": clients,
        "concurrent": dict(counts),
        "after_expiry": after_expiry[0],
    }
    destination = ROOT / "target" / "distributed-rate-limit-result.json"
    destination.parent.mkdir(exist_ok=True)
    destination.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"Saved evidence: {destination}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--init-env", action="store_true")
    options = parser.parse_args()
    if options.init_env:
        initialize_env()
    else:
        verify_stack()


if __name__ == "__main__":
    main()
