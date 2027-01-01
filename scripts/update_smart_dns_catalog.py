#!/usr/bin/env python3
"""Update catalog/smart-dns.json from Noktomezo/RussiaFancyLists.

- Uses only Python standard library (zero pip dependencies).
- Fetches only allowlisted raw URLs over strict HTTPS.
- Probes every DoH endpoint with a real RFC 8484 DNS wireformat query (`A example.com`).
- Preserves existing catalog/smart-dns.json if zero valid entries pass verification.
- Avoids churn commits: only writes when normalized entries actually change.
"""

from __future__ import annotations

import base64
import datetime as dt
import ipaddress
import json
import re
import ssl
import struct
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
CATALOG_PATH = REPO_ROOT / "catalog" / "smart-dns.json"

UPSTREAM_BASE = "https://raw.githubusercontent.com/Noktomezo/RussiaFancyLists/main"
PROVIDERS_URL = f"{UPSTREAM_BASE}/src/russiafancylists/config/providers.json"
HOSTS_URL_TEMPLATE = f"{UPSTREAM_BASE}/lists/hosts/{{key}}-no-crutch.hosts"

MAX_ENTRIES = 100
MAX_CATALOG_BYTES = 200 * 1024  # Safely below Android's 256 KiB limit
MAX_DOMAINS_PER_ENTRY = 400
REQUEST_TIMEOUT_SEC = 8
USER_AGENT = "Snapper-Catalog-Updater/1.0"

# Allowlisted upstream providers: key -> (preferred doh_endpoints subkeys, display name)
ALLOWLISTED_PROVIDERS: dict[str, tuple[tuple[str, ...], str]] = {
    "geohide": (("geohide_eu", "geohide_us"), "GeoHide"),
    "malw": (("malw",), "ImMALWARE"),
    "comss": (("comss",), "Comss"),
    "xbox-dns": (("xbox_dns",), "Xbox DNS"),
    "dns-ai": (("dns_ai",), "dns-ai"),
    "bezmezhau": (("bezmezhau",), "Bezmezhau"),
    "astracat": (("astracat",), "AstraCat"),
    "wl-dns": (("wl_dns",), "WL DNS"),
}

SUPERCELL_SUFFIXES = (
    "brawlstarsgame.com",
    "brawlstars.com",
    "clashofclans.com",
    "clashroyaleapp.com",
    "supercell.com",
    "supercellgames.com",
    "supercellid.com",
    "supercellstore.com",
)

AI_SUFFIXES = (
    "openai.com",
    "chatgpt.com",
    "oaistatic.com",
    "oaiusercontent.com",
    "anthropic.com",
    "claude.ai",
    "claude.com",
    "gemini.google.com",
    "aistudio.google.com",
    "generativelanguage.googleapis.com",
    "elevenlabs.io",
    "grok.com",
    "x.ai",
    "perplexity.ai",
    "copilot.microsoft.com",
    "sydney.bing.com",
    "edgeservices.bing.com",
    "designer.microsoft.com",
)

LABEL_RE = re.compile(r"^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")
IGNORED_HOSTS = frozenset(
    {
        "localhost",
        "localhost.localdomain",
        "local",
        "broadcasthost",
        "ip6-localhost",
        "ip6-loopback",
        "ip6-localnet",
        "ip6-mcastprefix",
        "ip6-allnodes",
        "ip6-allrouters",
        "ip6-allhosts",
    }
)


def make_ssl_context() -> ssl.SSLContext:
    ctx = ssl.create_default_context()
    ctx.check_hostname = True
    ctx.verify_mode = ssl.CERT_REQUIRED
    return ctx


def fetch_text(url: str, ctx: ssl.SSLContext) -> str:
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme != "https" or not parsed.hostname:
        raise ValueError(f"Non-HTTPS URL rejected: {url}")
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=REQUEST_TIMEOUT_SEC, context=ctx) as resp:
        if resp.status < 200 or resp.status >= 300:
            raise RuntimeError(f"HTTP {resp.status} for {url}")
        raw = resp.read(1024 * 1024 + 1)
        if len(raw) > 1024 * 1024:
            raise RuntimeError(f"Response too large for {url}")
        return raw.decode("utf-8", errors="replace")


def validate_doh_url(raw_url: str) -> str | None:
    candidate = raw_url.strip()
    if not candidate or any(ch.isspace() for ch in candidate):
        return None
    parsed = urllib.parse.urlparse(candidate)
    if parsed.scheme.lower() != "https":
        return None
    if not parsed.hostname or parsed.username or parsed.password:
        return None
    return candidate


def normalize_domain(raw: str) -> str | None:
    value = raw.strip().lower()
    if not value or any(ch.isspace() for ch in value):
        return None
    while value.startswith("*."):
        value = value[2:]
    while value.startswith("www."):
        value = value[4:]
    while value.endswith("."):
        value = value[:-1]
    if not value or value in IGNORED_HOSTS:
        return None
    # Reject bare IPv4 / IPv6
    try:
        ipaddress.ip_address(value)
        return None
    except ValueError:
        pass
    try:
        ascii_host = value.encode("idna").decode("ascii").lower()
    except UnicodeError:
        return None
    if "." not in ascii_host or len(ascii_host) > 253:
        return None
    labels = ascii_host.split(".")
    if any(not LABEL_RE.match(label) for label in labels):
        return None
    return ascii_host


def parse_hosts_domains(hosts_text: str) -> list[str]:
    domains: set[str] = set()
    for raw_line in hosts_text.splitlines():
        line = raw_line.split("#", 1)[0].strip()
        if not line:
            continue
        parts = line.split()
        if len(parts) < 2:
            continue
        try:
            ip = ipaddress.ip_address(parts[0])
        except ValueError:
            continue
        if ip.is_loopback or ip.is_multicast or ip.is_unspecified:
            continue
        for token in parts[1:]:
            norm = normalize_domain(token)
            if norm:
                domains.add(norm)
    return sorted(domains)


def russian_domain_word(count: int) -> str:
    n = count % 100
    if 11 <= n <= 14:
        return "доменов"
    last = count % 10
    if last == 1:
        return "домен"
    if 2 <= last <= 4:
        return "домена"
    return "доменов"


def matches_suffix(domain: str, suffixes: tuple[str, ...]) -> bool:
    return any(domain == s or domain.endswith("." + s) for s in suffixes)


def build_dns_query(hostname: str) -> bytes:
    header = struct.pack("!HHHHHH", 0x1234, 0x0100, 1, 0, 0, 0)
    qname = b"".join(bytes([len(label)]) + label.encode("ascii") for label in hostname.split(".")) + b"\x00"
    question = qname + struct.pack("!HH", 1, 1)  # QTYPE=A, QCLASS=IN
    return header + question


def is_valid_dns_noerror(payload: bytes) -> bool:
    if len(payload) < 12:
        return False
    _, flags, _, _, _, _ = struct.unpack("!HHHHHH", payload[:12])
    is_response = (flags & 0x8000) != 0
    rcode = flags & 0x000F
    return is_response and rcode == 0


def probe_doh(doh_url: str, ctx: ssl.SSLContext) -> tuple[bool, str]:
    query = build_dns_query("example.com")
    # Try RFC 8484 POST first
    req = urllib.request.Request(
        doh_url,
        data=query,
        method="POST",
        headers={
            "Content-Type": "application/dns-message",
            "Accept": "application/dns-message",
            "User-Agent": USER_AGENT,
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=REQUEST_TIMEOUT_SEC, context=ctx) as resp:
            if resp.status == 200:
                body = resp.read(65536)
                if is_valid_dns_noerror(body):
                    return True, "POST NOERROR"
                return False, "POST invalid/non-NOERROR DNS response"
            return False, f"POST HTTP {resp.status}"
    except urllib.error.HTTPError as err:
        if err.code not in (405, 415):
            return False, f"POST HTTP {err.code}"
    except Exception as exc:
        return False, f"POST {type(exc).__name__}: {exc}"

    # Fallback: RFC 8484 GET ?dns=<base64url>
    b64 = base64.urlsafe_b64encode(query).rstrip(b"=").decode("ascii")
    sep = "&" if "?" in doh_url else "?"
    get_url = f"{doh_url}{sep}dns={b64}"
    get_req = urllib.request.Request(
        get_url,
        method="GET",
        headers={"Accept": "application/dns-message", "User-Agent": USER_AGENT},
    )
    try:
        with urllib.request.urlopen(get_req, timeout=REQUEST_TIMEOUT_SEC, context=ctx) as resp:
            if resp.status == 200:
                body = resp.read(65536)
                if is_valid_dns_noerror(body):
                    return True, "GET NOERROR"
                return False, "GET invalid/non-NOERROR DNS response"
            return False, f"GET HTTP {resp.status}"
    except Exception as exc:
        return False, f"GET {type(exc).__name__}: {exc}"


def build_entries(ctx: ssl.SSLContext, today: str) -> list[dict[str, Any]]:
    providers_raw = json.loads(fetch_text(PROVIDERS_URL, ctx))
    if not isinstance(providers_raw, list):
        raise RuntimeError("providers.json root must be a list")

    by_key: dict[str, dict[str, Any]] = {}
    for item in providers_raw:
        if isinstance(item, dict) and isinstance(item.get("key"), str):
            by_key[item["key"]] = item

    supercell_entries: list[dict[str, Any]] = []
    ai_entries: list[dict[str, Any]] = []
    full_entries: list[dict[str, Any]] = []

    for key, (doh_keys, display_name) in ALLOWLISTED_PROVIDERS.items():
        provider = by_key.get(key)
        if not provider:
            print(f"[SKIP] {key}: not found in providers.json")
            continue
        doh_map = provider.get("doh_endpoints")
        if not isinstance(doh_map, dict):
            print(f"[SKIP] {key}: no doh_endpoints")
            continue

        candidate_urls: list[tuple[str, str]] = []
        for subkey in doh_keys:
            raw_url = doh_map.get(subkey)
            if isinstance(raw_url, str):
                valid = validate_doh_url(raw_url)
                if valid:
                    candidate_urls.append((subkey, valid))
        for subkey, raw_url in doh_map.items():
            if any(subkey == existing for existing, _ in candidate_urls):
                continue
            if isinstance(raw_url, str):
                valid = validate_doh_url(raw_url)
                if valid:
                    candidate_urls.append((subkey, valid))
        if not candidate_urls:
            print(f"[SKIP] {key}: invalid/missing HTTPS DoH URL")
            continue

        hosts_url = HOSTS_URL_TEMPLATE.format(key=key)
        try:
            hosts_text = fetch_text(hosts_url, ctx)
        except Exception as exc:
            print(f"[SKIP] {key}: failed to fetch {hosts_url} ({exc})")
            continue

        domains = parse_hosts_domains(hosts_text)
        if not domains:
            print(f"[SKIP] {key}: no valid domains in hosts list")
            continue

        doh_url = None
        chosen_subkey = ""
        detail = ""
        for subkey, url in candidate_urls:
            ok, probe_detail = probe_doh(url, ctx)
            if ok:
                doh_url = url
                chosen_subkey = subkey
                detail = probe_detail
                break
            print(f"[DEAD] {key}/{subkey} ({url}): {probe_detail}")
        if not doh_url:
            continue

        effective_name = display_name
        if key == "geohide":
            effective_name = "GeoHide EU" if chosen_subkey.endswith("_eu") else "GeoHide US" if chosen_subkey.endswith("_us") else display_name
        print(f"[LIVE] {key}/{chosen_subkey} ({doh_url}): {detail}, domains={len(domains)}")

        sc_domains = [d for d in domains if matches_suffix(d, SUPERCELL_SUFFIXES)]
        ai_domains = [d for d in domains if matches_suffix(d, AI_SUFFIXES)]
        # Avoid splitting tiny providers (e.g. Comss with 5 domains) into redundant near-identical cards.
        should_split_thematic = len(domains) > 10

        emitted_thematic_full_match = False
        if should_split_thematic and len(sc_domains) >= 2:
            supercell_entries.append(
                {
                    "id": f"rfl-{key}-supercell",
                    "name": f"{effective_name} — Supercell / Brawl Stars",
                    "protocol": "DOH",
                    "server": doh_url,
                    "apps": ["com.supercell.brawlstars"],
                    "domains": sc_domains[:MAX_DOMAINS_PER_ENTRY],
                    "note": "Источник: Noktomezo/RussiaFancyLists (Supercell / Brawl Stars). Сторонний DNS-сервер.",
                    "verifiedAt": today,
                }
            )
            if len(sc_domains) == len(domains):
                emitted_thematic_full_match = True

        if should_split_thematic and len(ai_domains) >= 2:
            ai_entries.append(
                {
                    "id": f"rfl-{key}-ai",
                    "name": f"{effective_name} — AI-сервисы",
                    "protocol": "DOH",
                    "server": doh_url,
                    "apps": [],
                    "domains": ai_domains[:MAX_DOMAINS_PER_ENTRY],
                    "note": "Источник: Noktomezo/RussiaFancyLists (AI-сервисы). Сторонний DNS-сервер.",
                    "verifiedAt": today,
                }
            )
            if len(ai_domains) == len(domains):
                emitted_thematic_full_match = True

        if not emitted_thematic_full_match:
            capped = domains[:MAX_DOMAINS_PER_ENTRY]
            word = russian_domain_word(len(capped))
            note = "Источник: Noktomezo/RussiaFancyLists (no-crutch). Сторонний DNS-сервер."
            if len(domains) > MAX_DOMAINS_PER_ENTRY:
                note = (
                    f"Источник: Noktomezo/RussiaFancyLists (no-crutch, первые {MAX_DOMAINS_PER_ENTRY} "
                    f"из {len(domains)} доменов). Сторонний DNS-сервер."
                )
            full_entries.append(
                {
                    "id": f"rfl-{key}-all",
                    "name": f"{effective_name} ({len(capped)} {word})",
                    "protocol": "DOH",
                    "server": doh_url,
                    "apps": [],
                    "domains": capped,
                    "note": note,
                    "verifiedAt": today,
                }
            )

    supercell_entries.sort(key=lambda e: e["id"])
    ai_entries.sort(key=lambda e: e["id"])
    full_entries.sort(key=lambda e: e["id"])
    combined = (supercell_entries + ai_entries + full_entries)[:MAX_ENTRIES]
    return combined


def strip_verified_at(entries: list[dict[str, Any]]) -> list[dict[str, Any]]:
    return [{k: v for k, v in e.items() if k != "verifiedAt"} for e in entries]


def main() -> int:
    today = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%d")
    ctx = make_ssl_context()
    new_entries = build_entries(ctx, today)

    if not new_entries:
        print("[ERROR] No live Smart DNS entries verified; leaving existing catalog untouched.", file=sys.stderr)
        return 1

    # Skip writing if semantic content (everything except verifiedAt) is unchanged
    if CATALOG_PATH.is_file():
        try:
            existing = json.loads(CATALOG_PATH.read_text(encoding="utf-8"))
            existing_entries = existing.get("entries", [])
            if isinstance(existing_entries, list) and strip_verified_at(existing_entries) == strip_verified_at(new_entries):
                print(f"[NOOP] Catalog unchanged ({len(new_entries)} live entries).")
                return 0
        except Exception as exc:
            print(f"[WARN] Could not parse existing catalog ({exc}); rewriting.")

    catalog = {
        "schemaVersion": 1,
        "updatedAt": today,
        "entries": new_entries,
    }
    encoded = (json.dumps(catalog, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    if len(encoded) > MAX_CATALOG_BYTES:
        print(
            f"[ERROR] Generated catalog size {len(encoded)} B exceeds limit {MAX_CATALOG_BYTES} B.",
            file=sys.stderr,
        )
        return 1

    CATALOG_PATH.parent.mkdir(parents=True, exist_ok=True)
    CATALOG_PATH.write_bytes(encoded)
    print(f"[UPDATED] Wrote {CATALOG_PATH} ({len(new_entries)} entries, {len(encoded)} bytes).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
