"""네트워크·실제 Docker·비밀값 없이 가짜 명령만 쓰는 배포 경계 모의 시험이다."""
import json
import os
import re
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
CAPABILITY = "mission-policy-v2"
REPOSITORY = "000000000000.dkr.ecr.us-east-1.amazonaws.com/fixture"
IMAGE = REPOSITORY + "@sha256:" + "a" * 64
RUNTIME = ("SPRING_DATASOURCE_URL=jdbc:mysql://db.invalid/example\nSPRING_DATASOURCE_USERNAME=fixture\n"
           "SPRING_DATASOURCE_PASSWORD=fixture-only\nSPRING_FLYWAY_USER=fixture\nSPRING_FLYWAY_PASSWORD=fixture-only\n")

FAKE = r'''
import hashlib,json,os,pathlib,signal,subprocess,sys
root=pathlib.Path(os.environ['FIXTURE_ROOT']);command=pathlib.Path(sys.argv[0]).name;args=sys.argv[1:]
with (root/'calls.jsonl').open('a') as stream:stream.write(json.dumps([command,args])+'\n')
mode=os.environ['FAILURE_MODE'];policy=root/'policy';running=root/'running'
if command=='aws':print(os.environ['RUNTIME'] if 'get-parameter' in args else 'fixture-only')
elif command=='curl':print('200',end='')
elif command=='python3':
    result=subprocess.run([os.environ['REAL_PYTHON'],*args]).returncode
    if result==0 and 'mark' in args and mode=='before-start-signal':os.kill(os.getppid(),signal.SIGTERM)
    sys.exit(result)
elif command=='docker':
    if args and args[0]=='login':sys.stdin.read()
    elif args[:2]==['container','ls']:
        if os.environ.get('HAS_APP','1')=='1':print('app-container')
    elif args[:2]==['image','inspect']:
        if '--format' in args:
            fmt=args[args.index('--format')+1];target=args[-1]==os.environ['TARGET_IMAGE']
            if fmt=='{{.Id}}':print('sha256:'+('a' if target else 'b')*64)
            elif 'RepoDigests' in fmt:print(json.dumps([args[-1]]))
            elif 'account-policy' in fmt:print(os.environ.get('TARGET_ACCOUNT_CAPABILITY','') if target else os.environ.get('PREVIOUS_ACCOUNT_CAPABILITY',''))
            else:print(os.environ.get('PREVIOUS_CAPABILITY','') if not target else os.environ['TARGET_CAPABILITY'])
    elif args and args[0]=='inspect':
        fmt=args[args.index('--format')+1]
        if 'com.docker.compose.project' in fmt:print(os.environ.get('CONTAINER_OWNER','app/app'))
        elif '.Image' in fmt:print(os.environ['PREVIOUS_IMAGE'])
        elif '.Mounts' in fmt:print('mounted')
        elif '.State.Running' in fmt and 'RestartPolicy' in fmt:print(running.read_text()+' '+policy.read_text())
        elif 'RestartPolicy' in fmt:print(policy.read_text())
        elif '.State.Running' in fmt:print(running.read_text())
    elif args and args[0]=='update':
        if os.environ.get('POLICY_CHANGE_IGNORED')!='1':policy.write_text('no')
    elif args and args[0]=='stop':running.write_text('false')
    elif args and args[0]=='compose':
        if '--images' in args:
            directory=args[args.index('--project-directory')+1]
            print(os.environ['PREVIOUS_IMAGE'] if pathlib.Path(directory)==root/'app' else os.environ['TARGET_IMAGE'])
        if 'run' in args:
            state=os.environ['DB_STATE']
            if (root/'starts').exists():state=os.environ.get('AFTER_BOOT_DB_STATE','partial')
            if state not in ('fresh','pre-v13','complete'):sys.exit(1)
            url='jdbc:mysql://db.invalid/example';configuration=hashlib.sha256('\0'.join([url,'fixture',url,'fixture']).encode()).hexdigest()
            if os.environ.get('TARGET_MISMATCH')=='1':configuration='b'*64
            print('MISSION_SCHEMA_PROBE='+json.dumps({'state':state,'databaseFingerprint':'c'*64,
                'configurationFingerprint':configuration,'accountV14':os.environ.get('ACCOUNT_V14')=='1','accountV14Possible':os.environ.get('ACCOUNT_POSSIBLE')=='1' or os.environ.get('ACCOUNT_V14')=='1'}))
        if 'up' in args:
            path=root/'starts';count=int(path.read_text())+1 if path.exists() else 1;path.write_text(str(count))
            running.write_text('true');policy.write_text('unless-stopped')
            if count==1 and mode not in ('before-migration','success'):
                if mode in ('INT','TERM'):os.kill(os.getppid(),getattr(signal,'SIG'+mode))
                sys.exit(1)
    elif args[:2]==['volume','create'] and mode=='before-migration':sys.exit(1)
'''


class DeploymentSchemaRollbackTest(unittest.TestCase):
    def fixture(self, **options):
        temporary=tempfile.TemporaryDirectory();self.addCleanup(temporary.cleanup)
        root=Path(temporary.name);dest=root/'app';dest.mkdir();binaries=root/'bin';binaries.mkdir()
        for name in ['aws','docker','curl','flock','sleep','python3']:
            executable=binaries/name;executable.write_text('#!'+sys.executable+'\n'+FAKE);executable.chmod(0o700)
        for name in ['docker-compose.yml','deployment-schema-guard.py']:(root/name).write_bytes((ROOT/name).read_bytes())
        # 테스트 전용 사본의 관리자 검사와 대상 디렉터리만 바꾸며 실제 배포 파일은 실행하지 않는다.
        script=(ROOT/'deploy.sh').read_text()
        self.assertEqual(script.count('if [ "$EUID" -ne 0 ]; then'),1)
        self.assertEqual(len(re.findall(r'^DEST=.*$',script,flags=re.MULTILINE)),1)
        script=script.replace('if [ "$EUID" -ne 0 ]; then','if false; then')
        script=re.sub(r'^DEST=.*$', 'DEST="'+str(dest)+'"',script,flags=re.MULTILINE);(root/'deploy.sh').write_text(script)
        previous=REPOSITORY+'@sha256:'+'b'*64
        (dest/'docker-compose.yml').write_text('services: {}\n');(dest/'.env').write_text('APP_IMAGE='+previous+'\n')
        (dest/'.env.runtime').write_text(RUNTIME);(root/'policy').write_text('unless-stopped');(root/'running').write_text('true')
        # CI·사용자 인증 환경을 상속하지 않는다. 외부 명령은 가짜 바이너리와 기본 파일 도구로 제한한다.
        env={'PATH':str(binaries)+os.pathsep+'/usr/bin:/bin','HOME':str(root),'TMPDIR':str(root),
             'FIXTURE_ROOT':str(root),'FAILURE_MODE':'ERR','PREVIOUS_CAPABILITY':'','PREVIOUS_IMAGE':previous,
             'REAL_PYTHON':sys.executable,'APP_PROFILE':'dev','TARGET_IMAGE':IMAGE,'TARGET_CAPABILITY':CAPABILITY,
             'DB_STATE':'pre-v13','RUNTIME':RUNTIME}
        env.update(options)
        return root,env

    def deploy(self,root,env):
        result=subprocess.run(['bash',str(root/'deploy.sh'),IMAGE],env=env,capture_output=True,text=True,timeout=25)
        calls=[json.loads(line) for line in (root/'calls.jsonl').read_text().splitlines()]
        starts=[a for c,a in calls if c=='docker' and a and a[0]=='compose' and 'up' in a]
        return result,calls,starts

    # 이미지 식별·호환과 미상 표식은 기존 앱을 멈추기 전에 거절한다.
    def test_precheck_rejects_before_stopping_existing_app(self):
        for marker in [False,True]:
            root,env=self.fixture(TARGET_CAPABILITY='' if not marker else CAPABILITY)
            if marker:
                state=root/'app/.mission-schema-state.json';state.write_text(json.dumps({'format':2,'epoch':'unknown'}));state.chmod(0o600)
            result,calls,starts=self.deploy(root,env)
            self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
            self.assertFalse(any(c=='docker' and a and a[0] in ('update','stop') for c,a in calls))

    # 새 DB와 실제 이관 전 확인이 가능한 경우에만 첫 전환을 진행하며 구버전 재시작 정책을 먼저 확인한다.
    def test_first_transition_requires_live_audit_after_quiescence(self):
        for state in ['fresh','pre-v13']:
            root,env=self.fixture(DB_STATE=state,FAILURE_MODE='success');result,calls,starts=self.deploy(root,env)
            self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)
            stopped=next(i for i,(c,a) in enumerate(calls) if c=='docker' and a and a[0]=='stop')
            audit=next(i for i,(c,a) in enumerate(calls) if c=='docker' and 'run' in a)
            self.assertLess(stopped,audit)
            record=json.loads((root/'app/.mission-schema-state.json').read_text());self.assertEqual(record['epoch'],CAPABILITY)

    # 실제 이관 전 실패만 구버전 복귀를 허용하고 감사 부재나 대상 불일치는 기동하지 않는다.
    def test_pre_migration_failure_and_unknown_target(self):
        root,env=self.fixture(FAILURE_MODE='before-migration');result,_,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),1)
        root,env=self.fixture(TARGET_MISMATCH='1');_,_,starts=self.deploy(root,env);self.assertEqual(starts,[])

    # V13 단독·부분 DDL·확인 불가와 재시작 정책 해제 실패는 이관용 앱도 기동하지 않는다.
    def test_partial_schema_and_restart_policy_failure_block_boot(self):
        for options in [{'DB_STATE':'partial'},{'DB_STATE':'v13-only'},{'POLICY_CHANGE_IGNORED':'1'},{'CONTAINER_OWNER':'legacy/manual','DB_STATE':'partial'}]:
            root,env=self.fixture(**options);result,_,starts=self.deploy(root,env)
            self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])

    # ERR·INT·TERM과 기동 직전 신호 뒤에는 중단 표식을 남겨 자동 첫 전환을 반복하지 않는다.
    def test_interruption_and_subsequent_attempt_are_blocked(self):
        for mode in ['ERR','INT','TERM','before-start-signal']:
            root,env=self.fixture(FAILURE_MODE=mode);result,_,starts=self.deploy(root,env)
            self.assertNotEqual(result.returncode,0);self.assertLessEqual(len(starts),1)
            self.assertTrue((root/'app/.mission-schema-state.json').exists())
            (root/'calls.jsonl').unlink()
            if (root/'starts').exists():(root/'starts').unlink()
            _,_,starts=self.deploy(root,env);self.assertEqual(starts,[])

    # V14 적용 가능성 이후에는 두 호환 라벨과 저장소 digest가 모두 맞는 복구만 허용한다.
    def test_completed_restart_and_account_boundary(self):
        for account_label in ['', 'wrong-policy', 'withdrawal-v1']:
            root,env=self.fixture(DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',
                PREVIOUS_CAPABILITY=CAPABILITY,ACCOUNT_V14='1',TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',
                PREVIOUS_ACCOUNT_CAPABILITY=account_label)
            result,_,starts=self.deploy(root,env);self.assertNotEqual(result.returncode,0)
            self.assertEqual(len(starts),2 if account_label=='withdrawal-v1' else 1)

    # 상향 전 DB가 V14 이전이었어도 시작 뒤에는 계정 가능성 표식을 유지한다. 기능 비활성도 면제가 아니다.
    def test_pending_account_upgrade_keeps_rollback_boundary(self):
        root,env=self.fixture(DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',ACCOUNT_POSSIBLE='1',
            PREVIOUS_CAPABILITY=CAPABILITY,TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',
            PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1',ACCOUNT_WITHDRAWAL_ENABLED='false')
        result,_,starts=self.deploy(root,env);self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),2)
        self.assertTrue(json.loads((root/'app/.mission-schema-state.json').read_text())['accountBoundary'])

    # 구버전 묶음이나 잘못된 대상 이미지 라벨은 최초 앱 중단 전에 막는다.
    def test_wrong_mission_label_blocks_before_quiescence(self):
        root,env=self.fixture(TARGET_CAPABILITY='mission-policy-v1');_,calls,starts=self.deploy(root,env)
        self.assertEqual(starts,[])
        self.assertFalse(any(c=='docker' and a and a[0]=='stop' for c,a in calls))


if __name__=='__main__':
    unittest.main()
