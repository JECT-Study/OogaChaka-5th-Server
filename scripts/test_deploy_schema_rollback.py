"""실제 배포·DB 없이 가짜 명령으로 스키마 경계의 자동 복귀를 검사한다."""
import hashlib
import json
import os
import re
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
CAPABILITY = "mission-policy-v1"
IMAGE = "registry.example.invalid/app@sha256:" + "a" * 64
RUNTIME = "SPRING_DATASOURCE_URL=jdbc:mysql://db.invalid/example\n"

FAKE = r'''
import json, os, pathlib, signal, subprocess, sys
root = pathlib.Path(os.environ['FIXTURE_ROOT'])
command = pathlib.Path(sys.argv[0]).name
args = sys.argv[1:]
with (root/'calls.jsonl').open('a') as stream:
    stream.write(json.dumps([command, args])+'\n')
mode = os.environ['FAILURE_MODE']
if command == 'aws':
    print('SPRING_DATASOURCE_URL='+os.environ.get('TARGET_DATABASE_URL','jdbc:mysql://db.invalid/example') if 'get-parameter' in args else 'fixture-only')
elif command == 'curl':
    print('200', end='')
elif command == 'python3':
    code = subprocess.run([os.environ['REAL_PYTHON'], *args]).returncode
    if code == 0 and 'mark' in args and mode == 'before-start-signal':
        os.kill(os.getppid(), signal.SIGTERM)
    sys.exit(code)
elif command == 'docker':
    if args and args[0] == 'login':
        sys.stdin.read()
    elif args[:2] == ['container','ls']:
        print('app-container')
    elif args[:2] == ['image','inspect']:
        if '--format' in args:
            print(os.environ.get('PREVIOUS_CAPABILITY',''))
    elif args and args[0] == 'inspect':
        fmt = args[args.index('--format')+1]
        if 'com.docker.compose.project' in fmt: print('app/app')
        elif '.Image' in fmt: print(os.environ['PREVIOUS_IMAGE'])
        elif '.Mounts' in fmt: print('mounted')
        elif '.State.Running' in fmt: print('true')
    elif args and args[0] == 'compose':
        if '--images' in args: print(os.environ['PREVIOUS_IMAGE'])
        if 'up' in args:
            count_path = root/'starts'
            count = int(count_path.read_text())+1 if count_path.exists() else 1
            count_path.write_text(str(count))
            if count == 1 and mode != 'before-migration':
                if mode in ('INT','TERM'):
                    os.kill(os.getppid(), getattr(signal,'SIG'+mode))
                sys.exit(1)
    elif args[:2] == ['volume','create'] and mode == 'before-migration':
        sys.exit(1)
'''


class DeploymentSchemaRollbackTest(unittest.TestCase):
    def fixture(self, *, mode='ERR', capability='', baseline=True, image=IMAGE):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        root = Path(temporary.name)
        dest = root/'app'
        dest.mkdir()
        binaries = root/'bin'
        binaries.mkdir()
        for name in ['aws','docker','curl','flock','sleep','python3']:
            executable = binaries/name
            executable.write_text('#!'+sys.executable+'\n'+FAKE)
            executable.chmod(0o700)
        for name in ['docker-compose.yml','deployment-schema-guard.py']:
            (root/name).write_bytes((ROOT/name).read_bytes())
        # 테스트 전용 사본의 관리자 검사와 대상 디렉터리만 바꾼다. 제품 배포 스크립트는 수정하지 않는다.
        script = (ROOT/'deploy.sh').read_text().replace('if [ "$EUID" -ne 0 ]; then','if false; then')
        script = re.sub(r'^DEST=.*$', 'DEST="'+str(dest)+'"', script, flags=re.MULTILINE)
        (root/'deploy.sh').write_text(script)
        (dest/'docker-compose.yml').write_text('services: {}\n')
        (dest/'.env').write_text('APP_IMAGE='+image+'\n')
        (dest/'.env.runtime').write_text(RUNTIME)
        state = dest/'.mission-schema-state.json'
        if baseline:
            url = 'jdbc:mysql://db.invalid/example'
            fingerprint = hashlib.sha256(json.dumps([url,url]).encode()).hexdigest()
            state.write_text(json.dumps({'format':1,'epoch':'pre-v13','databaseFingerprint':fingerprint}))
            state.chmod(0o600)
        env = dict(os.environ, PATH=str(binaries)+os.pathsep+os.environ['PATH'], FIXTURE_ROOT=str(root),
                   FAILURE_MODE=mode, PREVIOUS_CAPABILITY=capability, PREVIOUS_IMAGE=image,
                   REAL_PYTHON=sys.executable, APP_PROFILE='dev')
        return root, state, env

    def deploy(self, root, env):
        result = subprocess.run(['bash',str(root/'deploy.sh'),IMAGE],env=env,capture_output=True,text=True,timeout=20)
        calls = [json.loads(line) for line in (root/'calls.jsonl').read_text().splitlines()]
        starts = [args for command,args in calls if command=='docker' and args and args[0]=='compose' and 'up' in args]
        return result, calls, starts

    # 이관 전임이 입증된 동일 DB에서 시작 전 실패하면 기존 이미지의 복귀 경로를 유지한다.
    def test_confirmed_pre_migration_failure_preserves_rollback(self):
        root, state, env = self.fixture(mode='before-migration')
        result, _, starts = self.deploy(root,env)
        self.assertNotEqual(result.returncode,0)
        self.assertEqual(len(starts),1)
        self.assertEqual(json.loads(state.read_text())['epoch'],'pre-v13')

    # 기동 직전 또는 이관 도중의 ERR·INT·TERM은 표식을 남겨 미확인 이전 이미지 재기동을 막는다.
    def test_signals_and_error_block_incompatible_rollback(self):
        for mode in ['ERR','INT','TERM','before-start-signal']:
            with self.subTest(mode=mode):
                root, state, env = self.fixture(mode=mode)
                result, calls, starts = self.deploy(root,env)
                self.assertNotEqual(result.returncode,0)
                self.assertEqual(len(starts),0 if mode=='before-start-signal' else 1)
                self.assertEqual(json.loads(state.read_text())['epoch'],CAPABILITY)
                self.assertTrue(any(command=='docker' and args[:2]==['update','--restart=no'] for command,args in calls))

    # 실패 뒤 후속 배포에서도 경계 표식을 유지해 이전 이미지가 반복 복귀하지 않도록 한다.
    def test_subsequent_deployment_keeps_barrier(self):
        root,state,env=self.fixture()
        self.deploy(root,env)
        (root/'starts').unlink()
        (root/'calls.jsonl').unlink()
        result,_,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0)
        self.assertEqual(len(starts),1)
        self.assertEqual(json.loads(state.read_text())['epoch'],CAPABILITY)

    # 표식 누락·구버전 라벨·가변 태그는 호환성 확인으로 인정하지 않는다.
    def test_missing_evidence_and_mutable_image_block_rollback(self):
        for baseline,image in [(False,IMAGE),(True,'registry.example.invalid/app:mutable')]:
            with self.subTest(baseline=baseline,image=image):
                root,_,env=self.fixture(mode='before-migration' if not baseline else 'ERR',baseline=baseline,image=image,capability=CAPABILITY if baseline else '')
                _,_,starts=self.deploy(root,env)
                self.assertEqual(len(starts),0 if not baseline else 1)

    # 다른 DB의 이관 전 기록이나 미지원 후속 경계를 과거 이미지 재개 근거로 재사용하지 않는다.
    def test_database_change_and_unknown_epoch_fail_closed(self):
        for unknown_epoch in [False,True]:
            with self.subTest(unknown_epoch=unknown_epoch):
                root,state,env=self.fixture(mode='before-migration')
                if unknown_epoch:
                    record=json.loads(state.read_text())
                    record['epoch']='unsupported-future'
                    state.write_text(json.dumps(record))
                else:
                    env['TARGET_DATABASE_URL']='jdbc:mysql://other.invalid/example'
                result,_,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0)
                self.assertEqual(len(starts),0)

    # 불변 이미지에 호환 라벨이 확인되면 경계 이후에도 그 이미지로만 복귀한다.
    def test_immutable_compatible_image_can_rollback(self):
        root,_,env=self.fixture(capability=CAPABILITY)
        result,_,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0)
        self.assertEqual(len(starts),2)


if __name__=='__main__':
    unittest.main()
