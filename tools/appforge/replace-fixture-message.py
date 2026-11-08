import sys
from pathlib import Path
from xml.etree import ElementTree

path = Path(sys.argv[1])
tree = ElementTree.parse(path)
matches = tree.findall("./string[@name='fixture_message']")
if len(matches) != 1 or matches[0].text != "AppForge fixture original":
    raise SystemExit("Unexpected fixture resource")
matches[0].text = "AppForge fixture rebuilt"
tree.write(path, encoding="utf-8", xml_declaration=True)
