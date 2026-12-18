# Rebuild the original local script without putting a phone inventory in Git.
import hashlib
import json
from pathlib import Path

here = Path(__file__).resolve().parent
reference = (here / "reference.local.json").read_bytes()
expected = "d0edb6cc57af655f21c97b2145657bdb8578a8037932e5666fc626ada6f1cd3a"
if hashlib.sha256(reference).hexdigest() != expected:
    raise SystemExit("Reference missing or changed. Use the original private snapshot.")
if not isinstance(json.loads(reference), list):
    raise SystemExit("Invalid snapshot.")
template = (here / "restore.cmd.in").read_bytes()
payload = template.replace(b"@@REFERENCE_JSON@@", reference)
if hashlib.sha256(payload).hexdigest() != "164465765276b8a1e2fc37b0ac95ea789bcc4933fe75286b5bf96576cdc06e05":
    raise SystemExit("The generated file does not match the original.")
with (here / "POCO_Package_Restore.local.cmd").open("xb") as output:
    output.write(payload)
print("Created local script. No ADB commands were run.")
