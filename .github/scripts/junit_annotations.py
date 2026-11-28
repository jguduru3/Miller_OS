"""Prints GitHub error annotations for failing JUnit tests, so failures are readable on the run page.
Usage: python3 .github/scripts/junit_annotations.py <report.xml>...
"""
import sys
import xml.etree.ElementTree as ET


def clean(s: str) -> str:
    return s.replace("%", "%25").replace("\r", "").replace("\n", "%0A")


for path in sys.argv[1:]:
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError:
        continue
    for case in root.iter("testcase"):
        for bad in list(case.findall("failure")) + list(case.findall("error")):
            detail = (bad.get("message") or "") + "\n" + (bad.text or "")[:1500]
            print(f"::error title={case.get('classname')}.{case.get('name')}::{clean(detail)}")
