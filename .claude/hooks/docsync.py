#!/usr/bin/env python
"""Keeps the LLM-facing docs in step with the code (rule: .claude/rules/docs-sync.md).

  record  PostToolUse(Edit|Write|NotebookEdit): appends the changed file to this session's log. Prints nothing.
  check   Stop: regenerates docs/index/classes.md of every tree whose main Java changed, then, once per area per
          session, asks Claude to bring that area's docs in line (a blocking Stop: the reason is fed back and the
          turn continues). A doc already edited in the session is left out of the list.

State lives in the system temp folder: `<id>.log` (one appended line per edit, so overlapping hooks cannot lose
each other's lines) and `<id>.json` (written by `check` only). Nothing is written into the repository except the
generated class index. Shell edits (sed, git mv) are not seen: only the file tools are. Any failure exits 0 silently,
so the hook can never block work by breaking.
"""
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile

J = 'app/src/main/java/com/fanok/audiobooks/'
MAIN_JAVA = re.compile(r'app/src/main/java/.*\.java$')
# (area, pattern on the repo-relative path, docs that describe the area); the first match wins
AREAS = [
    ('source engine', J + r'source/|' + J + r'search/Provider\.java$|app/src/main/assets/sources/'
     r'|app/src/main/java/org/jsoup/',
     ['docs/index/source-engine.md', 'docs/howto.md (Adding an audiobook site: if the contract or registration changed)']),
    ('net', J + r'net/|app/src/main/res/xml/network_security_config\.xml$|app/src/main/res/raw/isrg_root',
     ['docs/index/net-search.md', 'docs/http-clients.md']),
    ('app constants', J + r'Consts\.java$',
     ['docs/index/core-data.md', 'docs/index/net-search.md', 'docs/http-clients.md (if USER_AGENT or the proxy changed)']),
    ('search, policy, region', J + r'(search|policy|region)/', ['docs/index/net-search.md']),
    ('cloud sync', J + r'sync/', ['docs/index/playback-sync.md', 'docs/cloud-sync.md']),
    ('playback, downloads, updates', J + r'(service|download|update|broadcasts)/', ['docs/index/playback-sync.md']),
    ('friends network', J + r'friends/',
     ['docs/index/friends.md', 'docs/friends-network.md (if a format, constant or the relay contract changed)']),
    ('ui and resources', J + r'(activity|fragment|adapter|widgets|android_equalizer)/|app/src/main/res/'
     r'|app/src/main/AndroidManifest\.xml$', ['docs/index/ui.md']),
    ('core and data', J + r'(presenter|model|pojo|room|util|interface_pacatge)/|' + J + r'[^/]+\.java$|app/schemas/'
     r'|app/proguard-rules\.pro$', ['docs/index/core-data.md']),
    ('tests', r'app/src/(test|androidTest)/', ['docs/index/tests.md']),
    ('build and stack', r'(app/)?build\.gradle$|settings\.gradle$|gradle\.properties$|gradlew(\.bat)?$'
     r'|gradle/wrapper/|\.github/workflows/', ['SPEC.md (Tech stack)', 'CLAUDE.md (commands)', 'docs/howto.md']),
    ('requirements and status', r'tasks/|INTENT\.md$|SPEC\.md$',
     ['PLAN.md', 'SPEC.md (if behaviour or an invariant changed)', 'INTENT.md (if a goal or accepted risk changed)',
      'docs/index/docs-map.md (if a doc was added or retired)']),
]


def locate(path, cwd):
    """(tree root, repo-relative path) of a file of this project or of one of its worktrees, else None."""
    project = (os.environ.get('CLAUDE_PROJECT_DIR') or cwd or os.getcwd()).replace('\\', '/').rstrip('/')
    p = path.replace('\\', '/')
    if not re.match(r'([A-Za-z]:)?/', p):
        p = (cwd or os.getcwd()).replace('\\', '/').rstrip('/') + '/' + p
    p = os.path.normpath(p).replace('\\', '/')
    for base in (project, re.sub(r'/\.claude/worktrees/[^/]+$', '', project)):
        low, prefix = p.lower(), base.lower() + '/'
        if not low.startswith(prefix):
            continue
        r = p[len(prefix):]
        m = re.match(r'(\.claude/worktrees/[^/]+)/(.+)', r)
        return (base + '/' + m.group(1), m.group(2)) if m else (base, r)
    return None


def files(session):
    folder = os.path.join(tempfile.gettempdir(), 'audiobooks-docsync')
    os.makedirs(folder, exist_ok=True)
    name = hashlib.sha256(session.encode('utf-8')).hexdigest()[:24]
    return os.path.join(folder, name + '.log'), os.path.join(folder, name + '.json')


def record(event):
    data = event.get('tool_input') or {}
    path = data.get('file_path') or data.get('notebook_path') or (event.get('tool_response') or {}).get('filePath')
    found = path and locate(path, event.get('cwd'))
    if found:
        with open(files(event['session_id'])[0], 'a', encoding='utf-8') as f:
            f.write(found[1] + '\t' + found[0] + '\n')  # one short write: appends do not interleave


def check(event):
    log, state_file = files(event['session_id'])
    try:
        with open(log, encoding='utf-8') as f:
            edits = [line.rstrip('\n').split('\t') for line in f if '\t' in line]
    except OSError:
        return
    try:
        with open(state_file, encoding='utf-8') as f:
            state = json.load(f)
    except (OSError, ValueError):
        state = {'asked': [], 'generated': 0}

    # the class index: once per tree whose main Java changed since the last successful run
    roots = sorted({root for r, root in edits[state['generated']:] if MAIN_JAVA.match(r)})
    ok = True
    for root in roots:
        script = os.path.join(root, 'tools', 'docmap', 'gen_classes.py')
        try:
            ok = (not os.path.exists(script) or subprocess.call(
                [sys.executable, script], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL) == 0) and ok
        except OSError:
            ok = False
    if ok:
        state['generated'] = len(edits)

    lines = []
    if not event.get('stop_hook_active'):  # a Stop that follows our own block asks nothing and consumes nothing
        touched = {r for r, _ in edits}
        changed = {}
        for r, _ in edits:
            for area, pattern, _docs in AREAS:
                if re.match(pattern, r):
                    names = changed.setdefault(area, [])
                    if os.path.basename(r) not in names:
                        names.append(os.path.basename(r))
                    break
        for area, _pattern, docs in AREAS:
            if area not in changed or area in state['asked']:
                continue
            state['asked'].append(area)
            todo = [d for d in docs if d.split(' ')[0] not in touched]
            if todo:
                names = changed[area]
                lines.append('- %s (%s%s) -> %s' % (area, ', '.join(names[:3]), ', …' if len(names) > 3 else '',
                                                    '; '.join(todo)))
    tmp = state_file + '.tmp'
    with open(tmp, 'w', encoding='utf-8') as f:
        json.dump(state, f)
    os.replace(tmp, state_file)
    if lines:
        sys.stdout.write(json.dumps({'decision': 'block', 'reason':
                         'Doc sync (.claude/rules/docs-sync.md): this session changed code or requirements in\n'
                         + '\n'.join(lines) + '\nFor each line: if a class role, flow, invariant, extension point, '
                         'command, requirement or status described there changed, update that doc now (smallest '
                         'edit, no rewrite); if nothing described there changed, say so in one line. Then finish. '
                         'You will not be asked again for these areas in this session.'}))


def main():
    action = {'record': record, 'check': check}.get(sys.argv[1] if len(sys.argv) == 2 else '')
    try:
        event = json.loads(sys.stdin.buffer.read().decode('utf-8'))
        if action and isinstance(event, dict) and event.get('session_id'):
            action(event)
    except Exception:
        pass


if __name__ == '__main__':
    main()
