"""Generate Android resources from the staged, declarative app configuration."""
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as xml
from pathlib import Path

ANDROID = 'http://schemas.android.com/apk/res/android'
xml.register_namespace('android', ANDROID)


def attributes(**values):
    return {f'{{{ANDROID}}}{key}': value for key, value in values.items()}


def add_link(activity, link):
    match = re.fullmatch(r'([a-z][a-z0-9+.-]*)://([a-z0-9.-]*)', link)
    if not match or match[1] in ('javascript', 'file', 'data', 'content', 'http', 'intent', 'blob', 'about'):
        raise ValueError('Invalid deep link')
    scheme, host = match.groups()
    if scheme == 'https' and not host:
        raise ValueError('HTTPS links require a host')
    options = attributes(autoVerify='true') if scheme == 'https' else {}
    intent = xml.SubElement(activity, 'intent-filter', options)
    xml.SubElement(intent, 'action', attributes(name='android.intent.action.VIEW'))
    for category in ['DEFAULT', 'BROWSABLE']:
        xml.SubElement(intent, 'category', attributes(name='android.intent.category.' + category))
    data = attributes(scheme=scheme)
    if host:
        data.update(attributes(host=host))
    xml.SubElement(intent, 'data', data)


def configure(main, source, config):
    manifest = main / 'AndroidManifest.xml'
    tree = xml.parse(manifest)
    activity = tree.find('application/activity')
    orientation = config.get('orientation', 'auto')
    if orientation not in ['portrait', 'landscape', 'auto']:
        raise ValueError('Invalid orientation')
    if orientation != 'auto':
        activity.attrib.update(attributes(screenOrientation=orientation))
    resources = xml.Element('resources')
    for key in ['permissions', 'deepLinks']:
        items = xml.SubElement(resources, 'string-array', name='porth_' + key.lower())
        for value in dict.fromkeys(config.get(key, [])):
            xml.SubElement(items, 'item').text = value
            if key == 'deepLinks':
                add_link(activity, value)
            elif not re.fullmatch('[A-Z][A-Z0-9_]*', value):
                raise ValueError('Invalid Android permission')
            elif value != 'INTERNET':
                tree.getroot().insert(0, xml.Element('uses-permission', attributes(name='android.permission.' + value)))
    tree.write(manifest, encoding='utf-8')
    res = main / 'res'
    xml.ElementTree(resources).write(res / 'values/porth.xml')
    color = config.get('backgroundColor', '#FFFFFF')
    if not re.fullmatch('#[a-fA-F0-9]{6}', color):
        raise ValueError('Invalid splash color')
    colors = res / 'values/colors.xml'
    palette = xml.parse(colors)
    palette.find("color[@name='splash_background']").text = color
    palette.write(colors)
    if (source / 'icon.png').exists() or (source / 'splash.png').exists():
        subprocess.run(['java', '-Djava.awt.headless=true', str(Path(__file__).with_name('Icons.java')),
                        str(source), str(res)], check=True)


if __name__ == '__main__':
    metadata = Path(sys.argv[1])
    configure(Path(sys.argv[2]), metadata.parent, json.loads(metadata.read_text()).get('identity', {}))
