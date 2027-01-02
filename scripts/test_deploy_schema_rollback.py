"""네트워크·실제 Docker·비밀값 없이 가짜 명령만 쓰는 배포 경계 모의 시험이다."""
import hashlib
import json
import os
import re
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(os.environ.get("PR34_SOURCE_ROOT", Path(__file__).resolve().parents[1]))
CAPABILITY = "mission-policy-v2"
REPOSITORY = "000000000000.dkr.ecr.us-east-1.amazonaws.com/fixture"
IMAGE = REPOSITORY + "@sha256:" + "a" * 64
RUNTIME = ("SPRING_DATASOURCE_URL=jdbc:mysql://db.invalid/example\nSPRING_DATASOURCE_USERNAME=fixture\n"
           "SPRING_DATASOURCE_PASSWORD=fixture-only\nSPRING_FLYWAY_USER=fixture\nSPRING_FLYWAY_PASSWORD=fixture-only\n")

FAKE = r'''
import datetime,hashlib,json,os,pathlib,signal,subprocess,sys,time
root=pathlib.Path(os.environ['FIXTURE_ROOT']);command=pathlib.Path(sys.argv[0]).name;args=sys.argv[1:]
with (root/'calls.jsonl').open('a') as stream:stream.write(json.dumps([command,args])+'\n')
mode=os.environ['FAILURE_MODE'];policy=root/'policy';running=root/'running';retries=root/'retries'
images_path=root/'images.json';images=json.loads(images_path.read_text()) if images_path.exists() else {}
def image_id(reference):
    return reference if reference.startswith('sha256:') else 'sha256:'+hashlib.sha256(reference.encode()).hexdigest()
for prefix in ['PREVIOUS','TARGET']:
    reference=os.environ[prefix+'_IMAGE'];identity=image_id(reference)
    images[identity]={'reference':reference,'labels':json.loads(os.environ[prefix+'_LABELS'])}
temporary=images_path.with_suffix('.'+str(os.getpid())+'.tmp');temporary.write_text(json.dumps(images));os.replace(temporary,images_path)
containers_path=root/'container-images.json'
containers=json.loads(containers_path.read_text()) if containers_path.exists() else {'app-container':image_id(os.environ['PREVIOUS_IMAGE'])}
owners_path=root/'container-owners.json';owners=json.loads(owners_path.read_text()) if owners_path.exists() else {'app-container':os.environ.get('CONTAINER_OWNER','app/app')}
archives_path=root/'archived-ids.json';archives=json.loads(archives_path.read_text()) if archives_path.exists() else []
archive_running_path=root/'archived-running.json';archive_running=json.loads(archive_running_path.read_text()) if archive_running_path.exists() else {}
def state_of(container):return archive_running.get(container,'false') if container in archives else running.read_text()
def configured_image(directory):
    if os.environ.get('APP_IMAGE'):return os.environ['APP_IMAGE']
    values=dict(line.split('=',1) for line in (pathlib.Path(directory)/'.env').read_text().splitlines() if '=' in line)
    return values['APP_IMAGE']
if command=='aws':print(os.environ['RUNTIME'] if 'get-parameter' in args else 'fixture-only')
elif command=='curl':
    if any('/containers/create?' in a for a in args):
        config=json.load(sys.stdin)
        if os.environ.get('LEGACY_COPY_FAILURE')=='1':
            (root/'clone-create-failed').write_text('yes');sys.exit(1)
        number=root/'clone-count';serial=int(number.read_text())+1 if number.exists() else 1;number.write_text(str(serial))
        container='restored-copy-'+str(serial);containers[container]=config['Image'];containers_path.write_text(json.dumps(containers))
        labels=config['Labels'];owners[container]=labels['com.docker.compose.project']+'/'+labels['com.docker.compose.service']
        owners_path.write_text(json.dumps(owners));(root/'current-id').write_text(container);running.write_text('false')
        value=config['HostConfig']['RestartPolicy'];policy.write_text(value['Name']);retries.write_text(str(value['MaximumRetryCount']))
        seconds,nanos=divmod(time.time_ns(),1_000_000_000)
        created_path=root/'created.json';created=json.loads(created_path.read_text()) if created_path.exists() else {}
        created[container]=datetime.datetime.fromtimestamp(seconds,datetime.timezone.utc).strftime('%Y-%m-%dT%H:%M:%S')+'.'+str(nanos).zfill(9)+'Z';created_path.write_text(json.dumps(created))
        (root/'clone-created.json').write_text(json.dumps({'container':container,'image':config['Image'],'owner':owners[container]}))
        print(json.dumps({'Id':hashlib.sha256(container.encode()).hexdigest()}));sys.exit(0)
    if os.environ.get('ROLLBACK_HEALTH_FAIL')=='1' and (root/'starts').exists() and int((root/'starts').read_text())>=2:
        print('503',end='');sys.exit(0)
    print('200',end='')
elif command=='python3':
    if 'finish-restart' in args and os.environ.get('FINISH_RESTART_FAIL')=='1':
        print('[deploy] 모의 정책 기록 정리 실패',file=sys.stderr);sys.exit(1)
    actual=list(args)
    if 'managed-ids' in actual and os.environ.get('MANAGED_IDS_FAIL')=='1':sys.exit(1)
    if 'managed-ids' in actual and os.environ.get('MANAGED_IDS_EMPTY')=='1':sys.exit(0)
    with (root/'guard-invocations.jsonl').open('a') as stream:stream.write(json.dumps(actual)+'\n')
    if os.environ.get('GUARD_FAKE_CLOCK')=='1' and actual and actual[0].endswith('deployment-schema-guard.py'):
        shim="import os,pathlib,runpy,sys,time; p=pathlib.Path(os.environ['FIXTURE_ROOT'])/'clock-offset'; real=time.time; time.time=lambda:real()+(float(p.read_text()) if p.exists() else 0); sys.argv=sys.argv[1:]; runpy.run_path(sys.argv[0],run_name='__main__')"
        result=subprocess.run([os.environ['REAL_PYTHON'],'-c',shim,*actual]).returncode
    else:result=subprocess.run([os.environ['REAL_PYTHON'],*actual]).returncode
    if result==0 and 'audit' in args:
        path=pathlib.Path(args[args.index('--audit')+1]);record=json.loads(path.read_text())
        if '--preflight' in args:
            record['issuedAt']-=int(os.environ.get('PREFLIGHT_AGE','0'))
            if os.environ.get('OTHER_PREFLIGHT_RUN')=='1':record['deploymentId']='another-run'
        elif os.environ.get('FRESH_AUDIT_EXPIRED')=='1':record['issuedAt']-=31
        path.write_text(json.dumps(record))
    if result==0 and ('plan-replacement' in args and os.environ.get('PLAN_TAKES_LONG')=='1' or 'mark' in args and os.environ.get('EXPIRE_BEFORE_START')=='1'):
        path=pathlib.Path(args[args.index('--audit')+1])
        if path.exists():
            record=json.loads(path.read_text());record['issuedAt']-=31;path.write_text(json.dumps(record))
    if result==0 and 'audit' in args and '--preflight' in args and os.environ.get('MARKER_CURRENT_EXECUTION')=='1':
        path=root/'app/.mission-schema-state.json'
        if path.exists():
            record=json.loads(path.read_text());record['deploymentId']=args[args.index('--deployment-id')+1];path.write_text(json.dumps(record))
    if result==0 and 'plan-replacement' in args and mode=='archive-after-plan':
        current=(root/'current-id').read_text()
        subprocess.run([str(root/'bin/docker'),'rename',current,'oogachaka-app.previous-injected'],check=True)
        (root/'plan-archive-interrupted').write_text('yes');os.kill(os.getppid(),signal.SIGTERM)
    if result==0 and 'mark' in args and mode=='before-start-signal':os.kill(os.getppid(),signal.SIGTERM)
    if result==0 and 'plan-replacement' in args and os.environ.get('UNKNOWN_SCOPE_AFTER_PLAN')=='1':(root/'unexpected-scope').write_text('present')
    if result==0 and 'plan-replacement' in args and mode=='after-plan-before-replacement':
        (root/'before-replacement-interrupted').write_text('yes');os.kill(os.getppid(),signal.SIGTERM)
    sys.exit(result)
elif command=='docker':
    aliases={hashlib.sha256(name.encode()).hexdigest():name for name in containers}
    if args and args[0] in ('inspect','update','stop','start','rm') and args[-1] in aliases:args[-1]=aliases[args[-1]]
    if args and args[0]=='rename' and args[1] in aliases:args[1]=aliases[args[1]]
    if args and args[0]=='login':sys.stdin.read()
    elif args[:2]==['container','ls']:
        if os.environ.get('INVENTORY_QUERY_FAIL')=='1' or '--filter' not in args and os.environ.get('EXACT_INVENTORY_FAIL')=='1':sys.exit(1)
        ids=([(root/'current-id').read_text()] if (root/'current-id').exists() else [])+archives
        filters=[args[i+1] for i,v in enumerate(args[:-1]) if v=='--filter']
        if any(v.startswith('name=') for v in filters):ids=([(root/'current-id').read_text()] if (root/'current-id').exists() else [])
        for query in filters:
            if query.startswith('label=com.docker.compose.project='):
                project=query.split('=',2)[2];ids=[c for c in ids if owners.get(c,os.environ.get('CONTAINER_OWNER','app/app')).split('/')[0]==project]
            if query.startswith('label=com.docker.compose.service='):
                service=query.split('=',2)[2];ids=[c for c in ids if owners.get(c,os.environ.get('CONTAINER_OWNER','app/app')).split('/')[-1]==service]
        print('\n'.join(hashlib.sha256(c.encode()).hexdigest() for c in dict.fromkeys(ids)))
    elif args[:2]==['image','inspect']:
        if '--format' in args:
            fmt=args[args.index('--format')+1];identity=image_id(args[-1]);record=images[identity]
            if fmt=='{{.Id}}':print(identity)
            elif 'RepoDigests' in fmt:print(json.dumps([record['reference']]))
            else:
                import re
                match=re.fullmatch(r'\{\{index \.Config\.Labels "([^"]+)"\}\}',fmt)
                if not match:sys.exit(2)
                labels=record['labels']
                print(labels.get(match.group(1),''))
    elif args and args[0]=='inspect':
        if '--type' in args:
            owner=owners[args[-1]].split('/')
            config={'Image':containers[args[-1]],'Config':{'Env':os.environ['RUNTIME'].splitlines(),'Labels':{
                'com.docker.compose.project':owner[0],'com.docker.compose.service':owner[1]}},
                'HostConfig':{'RestartPolicy':{'Name':'no','MaximumRetryCount':0}},'NetworkSettings':{'Networks':{}}}
            print(json.dumps([config]));sys.exit(0)
        fmt=args[args.index('--format')+1]
        if args[-1] in archives and 'RestartPolicy' in fmt:
            if fmt=='{{json .HostConfig.RestartPolicy}}':print(json.dumps({'Name':'no','MaximumRetryCount':0}))
            elif '.State.Running' in fmt:print(state_of(args[-1])+' no')
            elif 'MaximumRetryCount' in fmt:print('no 0')
            else:print('no')
        elif 'com.docker.compose.project' in fmt:print(os.environ.get('FORCE_CURRENT_OWNER') or owners.get(args[-1],os.environ.get('CONTAINER_OWNER','app/app')))
        elif fmt=='{{.Name}}':print('/oogachaka-app.previous-fixture' if args[-1] in archives else '/unrelated-app' if args[-1]=='unknown-app' else '/oogachaka-app')
        elif '.Image' in fmt:print(containers.get(args[-1],image_id(os.environ['PREVIOUS_IMAGE'])))
        elif '.Mounts' in fmt:print('' if mode=='before-migration' or args[-1]=='app-container' and os.environ.get('MARKET_VOLUME_MOUNTED','1')=='0' else 'mounted')
        elif fmt=='{{json .Config.Env}}':print(json.dumps(os.environ.get('CONTAINER_RUNTIME',os.environ.get('PREVIOUS_RUNTIME',os.environ['RUNTIME'])).splitlines()))
        elif '.Config.Env' in fmt:print('MARKET_IMAGE_DIR=/app/images')
        elif fmt=='{{json .Config.Entrypoint}}':print(json.dumps(['java','-jar','/app/app.jar']))
        elif fmt=='{{json .Config.Cmd}}':print('null')
        elif fmt=='{{.Id}}':print(hashlib.sha256(args[-1].encode()).hexdigest())
        elif fmt=='{{.Created}}':print(json.loads((root/'created.json').read_text()).get(args[-1],'2020-01-01T00:00:00.000000000Z'))
        elif fmt=='{{json .HostConfig.RestartPolicy}}':print(json.dumps({'Name':policy.read_text(),'MaximumRetryCount':int(retries.read_text())}))
        elif '.Config.WorkingDir' in fmt:print('/app')
        elif 'MaximumRetryCount' in fmt:print(policy.read_text()+' '+retries.read_text())
        elif '.State.Running' in fmt and 'RestartPolicy' in fmt:
            print(state_of(args[-1])+' '+('no' if args[-1] in archives else policy.read_text()))
        elif 'RestartPolicy' in fmt:print(policy.read_text())
        elif '.State.Running' in fmt:print(state_of(args[-1]))
    elif args and args[0]=='update':
        if os.environ.get('POLICY_CHANGE_IGNORED')!='1':
            value=next(a.split('=',1)[1] for a in args if a.startswith('--restart='))
            if os.environ.get('RESTART_ADJUST_FAIL')=='1' and value!='no' and (root/'starts').exists():sys.exit(1)
            name,_,count=value.partition(':');policy.write_text(name);retries.write_text(count or '0')
    elif args and args[0]=='stop':
        if args[-1] in archives:
            archive_running[args[-1]]='false';archive_running_path.write_text(json.dumps(archive_running))
            if not (root/'current-id').exists():running.write_text('false')
        else:running.write_text('false')
    elif args and args[0]=='start':
        if os.environ.get('LEGACY_START_FAIL')=='1':sys.exit(1)
        running.write_text('true')
    elif args and args[0]=='rename':
        if os.environ.get('RENAME_FAIL')=='1':
            (root/'rename-failed').write_text('yes');sys.exit(1)
        current=root/'current-id'
        if args[-1]=='oogachaka-app':
            current.write_text(args[1]);archives=[c for c in archives if c!=args[1]]
        elif current.exists() and current.read_text()==args[1]:
            archives.append(args[1]);archive_running[args[1]]=running.read_text();current.unlink()
        archives_path.write_text(json.dumps(archives));archive_running_path.write_text(json.dumps(archive_running))
    elif args and args[0]=='rm':
        if os.environ.get('CLONE_REMOVE_FAIL')=='1' and args[-1].startswith('restored-copy-'):
            (root/'clone-remove-failed').write_text('yes');sys.exit(1)
        if os.environ.get('ARCHIVE_CLEANUP_FAIL')=='1' and args[-1] in archives:
            (root/'archive-cleanup-failed').write_text('yes');sys.exit(1)
        current=root/'current-id'
        if current.exists() and current.read_text()==args[-1]:current.unlink()
        archives=[c for c in archives if c!=args[-1]];archives_path.write_text(json.dumps(archives))
    elif args and args[0]=='cp' and mode=='before-migration':
        (root/'copy-failed').write_text('true')
        print('fixture copy failure',file=sys.stderr);sys.exit(1)
    elif args and args[0]=='compose':
        if 'ps' in args:
            project=args[args.index('-p')+1]
            ids=([(root/'current-id').read_text()] if (root/'current-id').exists() else [])+archives
            ids=[c for c in dict.fromkeys(ids) if owners.get(c,os.environ.get('CONTAINER_OWNER','app/app')).split('/')[0]==project]
            if (root/'starts').exists() and os.environ.get('RESULT_MODE')=='missing':ids=[]
            if (root/'unexpected-scope').exists() or (root/'starts').exists() and os.environ.get('RESULT_MODE')=='unknown-extra':ids+=['unknown-app']
            print('\n'.join(hashlib.sha256(c.encode()).hexdigest() for c in ids));sys.exit(0)
        if '--format' in args and args[args.index('--format')+1]=='json':
            directory=pathlib.Path(args[args.index('--project-directory')+1])
            restart=os.environ.get('PREVIOUS_DECLARED_RESTART','unless-stopped') if configured_image(directory)==os.environ['PREVIOUS_IMAGE'] else os.environ.get('TARGET_DECLARED_RESTART','unless-stopped')
            print(json.dumps({'services':{'app':{'restart':restart}}}))
        if '--images' in args:
            directory=args[args.index('--project-directory')+1]
            print(configured_image(directory))
        if 'run' in args:
            if not (root/'volume-data').exists():sys.exit(1)
            if os.environ.get('PROBE_FAILURE')=='1':sys.exit(1)
            if os.environ.get('AFTER_COPY_TIMELINE_RESIDUE')=='1' and (root/'copy-failed').exists():sys.exit(1)
            state=os.environ['DB_STATE']
            if running.read_text()=='false':state=os.environ.get('AFTER_STOP_DB_STATE',state)
            if (root/'starts').exists():state=os.environ.get('AFTER_BOOT_DB_STATE','partial')
            if state not in ('fresh','pre-v13','complete'):sys.exit(1)
            url='jdbc:mysql://db.invalid/example';configuration=hashlib.sha256('\0'.join([url,'fixture',url,'fixture']).encode()).hexdigest()
            if os.environ.get('TARGET_MISMATCH')=='1':configuration='b'*64
            identity=('d' if running.read_text()=='false' and os.environ.get('AFTER_STOP_TARGET_CHANGED')=='1' else 'c')*64
            if pathlib.Path(args[args.index('--project-directory')+1]).name=='previous' and os.environ.get('PREVIOUS_TARGET_MISMATCH')=='1':identity='e'*64
            account_v14=(os.environ.get('ACCOUNT_V14')=='1' or
                (root/'starts').exists() and os.environ.get('AFTER_BOOT_ACCOUNT_V14')=='1' or
                (root/'copy-failed').exists() and os.environ.get('AFTER_COPY_FAILURE_ACCOUNT_V14')=='1')
            previous=os.environ.get('APP_IMAGE')==os.environ['PREVIOUS_IMAGE']
            if previous and os.environ.get('DELAY_PREVIOUS_AUDIT')=='1':
                clock=root/'clock-offset';clock.write_text(str((float(clock.read_text()) if clock.exists() else 0)+31))
            if previous and os.environ.get('STOP_RELEASE_AFTER_PREVIOUS')=='1':running.write_text('true')
            timeline_applied=os.environ.get('TIMELINE_APPLIED')=='1' or (root/'starts').exists() and os.environ.get('AFTER_BOOT_TIMELINE_APPLIED')=='1'
            timeline_possible=os.environ.get('PREVIOUS_TIMELINE_RESOURCE' if previous else 'TIMELINE_POSSIBLE')=='1'
            capability=os.environ.get('PREVIOUS_TIMELINE_CAPABILITY' if previous else 'TARGET_TIMELINE_CAPABILITY') or None
            record={'state':state,'databaseFingerprint':identity,
                'configurationFingerprint':configuration,'accountV14':account_v14,'accountV14Possible':os.environ.get('ACCOUNT_POSSIBLE')=='1' or account_v14,
                'timelineV15':bool(timeline_applied),'timelineV15Possible':timeline_possible,'missionTimelineCapability':capability,
                'timelineState':'complete' if timeline_applied else 'pending' if timeline_possible else 'absent',
                'timelineAbsenceProven':not timeline_applied and os.environ.get('PREVIOUS_TRIGGER_VISIBILITY' if previous else 'TRIGGER_VISIBILITY','1')=='1'}
            with (root/'probe-observations.jsonl').open('a') as stream:
                stream.write(json.dumps({'image':configured_image(args[args.index('--project-directory')+1]),'proof':record})+'\n')
            proof=json.dumps(record)
            if os.environ.get('DUPLICATE_PREVIOUS_CAPABILITY' if previous else 'DUPLICATE_TARGET_CAPABILITY')=='1':
                proof=proof[:-1]+',"missionTimelineCapability":"mission-text-timeline-v1"}'
            print('MISSION_SCHEMA_PROBE='+proof)
        if 'up' in args:
            path=root/'starts';count=int(path.read_text())+1 if path.exists() else 1;path.write_text(str(count))
            running.write_text('true')
            previous_current=(root/'current-id').read_text() if (root/'current-id').exists() else None
            if os.environ.get('REUSE_CONTAINER')!='1':
                generation=root/'container-generation';serial=int(generation.read_text())+1 if generation.exists() else 1;generation.write_text(str(serial))
                reference=configured_image(args[args.index('--project-directory')+1]);container='new-container-'+str(serial)
                containers[container]=image_id(reference);containers_path.write_text(json.dumps(containers));(root/'current-id').write_text(container)
                owners[container]=args[args.index('-p')+1]+'/app';owners_path.write_text(json.dumps(owners))
                created_path=root/'created.json';created=json.loads(created_path.read_text()) if created_path.exists() else {}
                seconds,nanos=divmod(time.time_ns(),1_000_000_000)
                created[container]=datetime.datetime.fromtimestamp(seconds,datetime.timezone.utc).strftime('%Y-%m-%dT%H:%M:%S')+'.'+str(nanos).zfill(9)+'Z';created_path.write_text(json.dumps(created))
                value=os.environ.get('PREVIOUS_DECLARED_RESTART','unless-stopped') if reference==os.environ['PREVIOUS_IMAGE'] else os.environ.get('TARGET_DECLARED_RESTART','unless-stopped')
                name,_,maximum=value.partition(':');policy.write_text(name);retries.write_text(maximum or '0')
            if os.environ.get('RESULT_MODE')=='missing':
                if (root/'current-id').exists():(root/'current-id').unlink()
                running.write_text('false')
            if os.environ.get('RESULT_MODE')=='known-extra' and previous_current:
                archives.append(previous_current);archive_running[previous_current]='true'
                archives_path.write_text(json.dumps(archives));archive_running_path.write_text(json.dumps(archive_running))
            if os.environ.get('RESULT_MODE')=='renamed-known' and (root/'current-id').exists():
                old=(root/'current-id').read_text();archives.append(old);archive_running[old]='true';(root/'current-id').unlink()
                archives_path.write_text(json.dumps(archives));archive_running_path.write_text(json.dumps(archive_running))
            if count==1 and mode not in ('before-migration','success'):
                if mode in ('INT','TERM'):os.kill(os.getppid(),getattr(signal,'SIG'+mode))
                sys.exit(1)
    elif args[:2]==['volume','create']:
        if os.environ.get('VOLUME_PREPARE_FAIL')=='1':sys.exit(1)
        path=root/'volume-data'
        if not path.exists():path.write_text('prepared-empty')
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
        (dest/'.env.runtime').write_text(RUNTIME);(root/'running').write_text('true')
        # CI·사용자 인증 환경을 상속하지 않는다. 외부 명령은 가짜 바이너리와 기본 파일 도구로 제한한다.
        env={'PATH':str(binaries)+os.pathsep+'/usr/bin:/bin','HOME':str(root),'TMPDIR':str(root),
             'FIXTURE_ROOT':str(root),'FAILURE_MODE':'ERR','PREVIOUS_CAPABILITY':'','PREVIOUS_IMAGE':previous,
             'REAL_PYTHON':sys.executable,'APP_PROFILE':'dev','TARGET_IMAGE':IMAGE,'TARGET_CAPABILITY':CAPABILITY,
             'DB_STATE':'pre-v13','RUNTIME':RUNTIME}
        env.update(options)
        (dest/'.env').write_text('APP_IMAGE='+env['PREVIOUS_IMAGE']+'\nAPP_PROFILE=dev\n')
        (dest/'.env.runtime').write_text(env.get('PREVIOUS_RUNTIME',RUNTIME))
        for name in env.get('MISSING_PREVIOUS_FILES','').split(','):
            if name:(dest/name).unlink()
        if env.get('HAS_APP','1')=='1':(root/'current-id').write_text('app-container')
        else:(root/'running').write_text('false')
        initial={'app-container':'sha256:'+hashlib.sha256(env['PREVIOUS_IMAGE'].encode()).hexdigest()} if env.get('HAS_APP','1')=='1' else {}
        (root/'container-images.json').write_text(json.dumps(initial))
        (root/'container-owners.json').write_text(json.dumps({name:env.get('CONTAINER_OWNER','app/app') for name in initial}))
        (root/'created.json').write_text(json.dumps({name:'2020-01-01T00:00:00.000000000Z' for name in initial}))
        if env.get('VOLUME_EXISTS','1')=='1':(root/'volume-data').write_text('existing-image-bytes')
        (root/'policy').write_text(env.get('ORIGINAL_POLICY','unless-stopped'))
        (root/'retries').write_text(env.get('ORIGINAL_RETRIES','0'))
        # 실제 이미지 계약을 독립 상수로 명시한다. 제품 가드의 조회 키나 부분 문자열에서 유도하지 않는다.
        target_labels={'com.oogachaka.mission-schema':env['TARGET_CAPABILITY']}
        previous_labels={'com.oogachaka.mission-schema':env['PREVIOUS_CAPABILITY']}
        if env.get('TARGET_ACCOUNT_CAPABILITY'):
            target_labels[env.get('TARGET_ACCOUNT_KEY','com.ject.oogachaka.account-policy')]=env['TARGET_ACCOUNT_CAPABILITY']
        if env.get('PREVIOUS_ACCOUNT_CAPABILITY'):
            previous_labels[env.get('PREVIOUS_ACCOUNT_KEY','com.ject.oogachaka.account-policy')]=env['PREVIOUS_ACCOUNT_CAPABILITY']
        env['TARGET_LABELS']=json.dumps(target_labels)
        env['PREVIOUS_LABELS']=json.dumps(previous_labels)
        return root,env

    def deploy(self,root,env):
        result=subprocess.run([env.get('DEPLOY_BASH','bash'),str(root/'deploy.sh'),env.get('DEPLOY_IMAGE',IMAGE)],env=env,capture_output=True,text=True,timeout=25)
        calls=[json.loads(line) for line in (root/'calls.jsonl').read_text().splitlines()]
        starts=[a for c,a in calls if c=='docker' and a and a[0]=='compose' and 'up' in a]
        if os.environ.get('PR34_MOCK_RESULTS'):
            output=Path(os.environ['PR34_MOCK_RESULTS']);output.mkdir(parents=True,exist_ok=True)
            number=len(list(output.glob('case-*.json')))+1
            record={'case':self.id(),'options':{k:v for k,v in env.items() if k in ('DB_STATE','AFTER_STOP_DB_STATE',
                'AFTER_BOOT_DB_STATE','FAILURE_MODE','TARGET_LABELS','PREVIOUS_LABELS','ORIGINAL_POLICY','ORIGINAL_RETRIES',
                'PROBE_FAILURE','TARGET_MISMATCH','HAS_APP','MISSING_PREVIOUS_FILES','TARGET_DECLARED_RESTART',
                'PREVIOUS_IMAGE','TARGET_IMAGE','PREVIOUS_DECLARED_RESTART','FINISH_RESTART_FAIL','RESTART_ADJUST_FAIL','FORCE_CURRENT_OWNER',
                'ARCHIVE_CLEANUP_FAIL','RENAME_FAIL','INVENTORY_QUERY_FAIL','MANAGED_IDS_EMPTY','MANAGED_IDS_FAIL',
                'MARKER_CURRENT_EXECUTION','DEPLOY_BASH','EXACT_INVENTORY_FAIL','MARKET_VOLUME_MOUNTED','CLONE_REMOVE_FAIL')},'returnCode':result.returncode,'calls':calls,
                'stdout':result.stdout,'stderr':result.stderr,'running':(root/'running').read_text(),
                'restartName':(root/'policy').read_text(),'maximumRetryCount':(root/'retries').read_text()}
            record['currentContainer']=(root/'current-id').read_text() if (root/'current-id').exists() else None
            record['containerImages']=json.loads((root/'container-images.json').read_text()) if (root/'container-images.json').exists() else {}
            for key,name in [('containerOwners','container-owners.json'),('archivedIds','archived-ids.json'),('archivedRunning','archived-running.json')]:
                record[key]=json.loads((root/name).read_text()) if (root/name).exists() else None
            for key,name in [('schemaState','.mission-schema-state.json'),('policyState','.mission-restart-policy.json')]:
                state=root/'app'/name;record[key]=json.loads(state.read_text()) if state.exists() else None
            probes=root/'probe-observations.jsonl';record['probes']=[json.loads(line) for line in probes.read_text().splitlines()] if probes.exists() else []
            invocations=root/'guard-invocations.jsonl';record['guardInvocations']=[json.loads(line) for line in invocations.read_text().splitlines()] if invocations.exists() else []
            (output/('case-%03d.json'%number)).write_text(json.dumps(record,ensure_ascii=False,indent=2))
        return result,calls,starts

    def assert_no_app_mutations(self,calls):
        probes=set()
        for command,args in calls:
            if command!='docker' or not args:continue
            if (args[0]=='compose' and 'run' in args and '--name' in args
                    and '--entrypoint' in args and args[args.index('--entrypoint')+1]=='java'
                    and '-Dloader.main=com.ject.oogachaka.global.config.MissionSchemaProbeCommand' in args
                    and 'org.springframework.boot.loader.launch.PropertiesLauncher' in args):
                name=args[args.index('--name')+1]
                self.assertRegex(name,r'^mission-schema-probe-[0-9a-f]{32}$');probes.add(name)
            if args[0] not in ('stop','update','start','rename','rm'):continue
            if args[:2]==['rm','-f'] and len(args)==3 and args[2] in probes:
                probes.remove(args[2]);continue
            self.fail('자체 프로브 정리 외 앱·타 대상 조작 호출: '+repr(args))

    def next_attempt(self,root,env,**changes):
        if (root/'calls.jsonl').exists():(root/'calls.jsonl').unlink()
        if (root/'starts').exists():(root/'starts').unlink()
        for name in ['guard-invocations.jsonl','probe-observations.jsonl','previous-proof-observed']:
            if (root/name).exists():(root/name).unlink()
        env.update(changes)
        if 'TARGET_IMAGE' in changes:env['DEPLOY_IMAGE']=changes['TARGET_IMAGE']
        return self.deploy(root,env)

    # 이관 뒤 다른 이미지의 관리 컨테이너로 교체돼도 같은 DB의 안전한 전진 복구를 막지 않는다.
    def test_replacement_forward_recovery(self):
        root,env=self.fixture(AFTER_BOOT_DB_STATE='complete',ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7')
        first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
        current=(root/'current-id').read_text();self.assertNotEqual(current,'app-container')
        images=json.loads((root/'container-images.json').read_text());self.assertNotEqual(images[current],images['app-container'])
        result,_,_=self.next_attempt(root,env,DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',FAILURE_MODE='success',
            PREVIOUS_IMAGE=IMAGE,PREVIOUS_LABELS=json.dumps({'com.oogachaka.mission-schema':CAPABILITY}),
            TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
        self.assertEqual(result.returncode,0);self.assertEqual((root/'running').read_text(),'true')

    # 승인 표식 보관 뒤 C0 원본으로 복귀하면 C1 자신의 정책과 혼동하지 않고 C0 의도만 복원한다.
    def test_replacement_retry_restores_verified_successor_intent(self):
        for source,successor in [('3','7'),('7','3')]:
            with self.subTest(source=source,successor=successor):
                root,env=self.fixture(AFTER_BOOT_DB_STATE='pre-v13',ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES=source,
                    PREVIOUS_DECLARED_RESTART='on-failure:'+source,TARGET_DECLARED_RESTART='on-failure:'+successor)
                first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
                (root/'app/.mission-schema-state.json').rename(root/'approved-schema-evidence.json')
                result,_,starts=self.next_attempt(root,env,DB_STATE='pre-v13',AFTER_BOOT_DB_STATE='pre-v13',FAILURE_MODE='before-migration')
                self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),1)
                self.assertEqual((root/'policy').read_text(),'on-failure');self.assertEqual((root/'retries').read_text(),source)
                images=json.loads((root/'container-images.json').read_text())
                self.assertEqual(images[(root/'current-id').read_text()],images['app-container'])

    # 정상 앱의 정책 보정 실패 후 수동 보정한 재배포는 낡은 이전 컨테이너 기록 때문에 막히지 않는다.
    def test_replacement_after_manual_policy_correction(self):
        root,env=self.fixture(FAILURE_MODE='success',RESTART_ADJUST_FAIL='1')
        first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
        self.assertEqual((root/'running').read_text(),'true')
        (root/'policy').write_text('unless-stopped');(root/'retries').write_text('0')
        result,_,_=self.next_attempt(root,env,DB_STATE='complete',FAILURE_MODE='success',RESTART_ADJUST_FAIL='0',
            PREVIOUS_IMAGE=IMAGE,PREVIOUS_LABELS=json.dumps({'com.oogachaka.mission-schema':CAPABILITY}))
        self.assertEqual(result.returncode,0)

    # 허용된 복귀 앱의 상태 확인도 실패한 뒤에는 차단 상태를 보존하고 검증된 전진 복구를 허용한다.
    def test_replacement_after_rollback_health_failure(self):
        root,env=self.fixture(AFTER_BOOT_DB_STATE='complete',PREVIOUS_CAPABILITY=CAPABILITY,ROLLBACK_HEALTH_FAIL='1')
        first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
        result,_,_=self.next_attempt(root,env,DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',FAILURE_MODE='success',
            ROLLBACK_HEALTH_FAIL='0',TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
        self.assertEqual(result.returncode,0)

    # 실패 컨테이너를 제거한 설치가 성공하면 잔여 정책 기록만 정리하고 다음 정상 배포도 성공한다.
    def test_replacement_absent_container_then_normal_deploy(self):
        root,env=self.fixture(AFTER_BOOT_DB_STATE='complete')
        first,_,starts=self.deploy(root,env);self.assertNotEqual(first.returncode,0);self.assertEqual(len(starts),1)
        removed=(root/'current-id').read_text()
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        (root/'current-id').unlink();(root/'running').write_text('false')
        result,calls,starts=self.next_attempt(root,env,DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',FAILURE_MODE='success',
            TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
        self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)
        self.assertNotEqual((root/'current-id').read_text(),removed)
        self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'unless-stopped')
        self.assertTrue(any(c=='python3' and 'find-forward-candidate' in a for c,a in calls))
        self.assertFalse((root/'app/.mission-restart-policy.json').exists())
        self.assertTrue((root/'app/.mission-schema-state.json').exists())
        result,_,_=self.next_attempt(root,env,PREVIOUS_IMAGE=env['TARGET_IMAGE'],
            PREVIOUS_LABELS=json.dumps({'com.oogachaka.mission-schema':CAPABILITY}),TARGET_IMAGE=REPOSITORY+'@sha256:'+'d'*64)
        self.assertEqual(result.returncode,0)

    # 다른 DB·설정·무관한 관리 주체는 앱 정지와 정책 변경 전에 구체적인 비밀 없는 사유로 거절한다.
    def test_replacement_mismatch_rejected_before_stop(self):
        for options in [{'PREVIOUS_RUNTIME':RUNTIME.replace('/example','/another')}, {'FORCE_CURRENT_OWNER':'unrelated/service'}]:
            with self.subTest(options=options):
                root,env=self.fixture(**options);result,calls,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
                self.assertFalse(any(c=='docker' and a and a[0] in ('stop','update') for c,a in calls))
                self.assertIn('[deploy]',result.stderr)
                self.assertIn('대상 설정' if 'PREVIOUS_RUNTIME' in options else '관리 대상',result.stderr)

    # 새 서버의 첫 설치가 실패한 뒤 설정 파일을 정리해도 확인된 정지 실패본만 전진 복구한다.
    def test_fresh_failed_installation_with_removed_settings_can_forward(self):
        root,env=self.fixture(HAS_APP='0',MISSING_PREVIOUS_FILES='docker-compose.yml,.env,.env.runtime',AFTER_BOOT_DB_STATE='complete')
        first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
        for name in ['docker-compose.yml','.env','.env.runtime']:
            path=root/'app'/name
            if path.exists():path.unlink()
        result,_,_=self.next_attempt(root,env,DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',FAILURE_MODE='success',
            TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
        self.assertEqual(result.returncode,0)

    # 정지 실패본이어도 관리 주체·교체 계획·DB·자신의 정책 출처를 입증하지 못하면 아무 앱도 조작하지 않는다.
    def test_stopped_forward_requires_recorded_replacement_before_mutation(self):
        for mismatch in ['owner','container','image','database','confirmation-time','policy','missing-record','missing-current-evidence']:
            with self.subTest(mismatch=mismatch):
                root,env=self.fixture(HAS_APP='0',MISSING_PREVIOUS_FILES='docker-compose.yml,.env,.env.runtime',
                    AFTER_BOOT_DB_STATE='complete')
                first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
                for name in ['docker-compose.yml','.env','.env.runtime']:
                    path=root/'app'/name
                    if path.exists():path.unlink()
                journal=root/'app/.mission-restart-policy.json'
                saved=json.loads(journal.read_text())
                if mismatch=='owner':env['FORCE_CURRENT_OWNER']='unrelated/app'
                elif mismatch=='container':saved['containerId']='unrelated-container'
                elif mismatch=='image':saved['currentReplacement']['imageId']='sha256:'+'f'*64
                elif mismatch=='database':saved['databaseFingerprint']='f'*64
                elif mismatch=='confirmation-time':saved['currentReplacement']['confirmedAtNanos']=10**30
                elif mismatch=='policy':saved['currentReplacement']['policy']={'Name':'on-failure','MaximumRetryCount':7}
                elif mismatch=='missing-current-evidence':saved.pop('currentReplacement')
                if mismatch=='missing-record':journal.unlink()
                else:journal.write_text(json.dumps(saved))
                result,calls,starts=self.next_attempt(root,env,DB_STATE='complete',FAILURE_MODE='success',
                    TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
                self.assertFalse(any(c=='docker' and a and a[0] in ('stop','update','start','rename') for c,a in calls))
                self.assertEqual((root/'running').read_text(),'false')
                self.assertEqual((root/'policy').read_text(),'no')

    # 컨테이너 없는 재설치가 다시 실패해도 근거 없는 이전 앱을 띄우지 않고 확인된 실패본만 전진 복구한다.
    def test_reinstallation_failure_does_not_start_unproven_source(self):
        for recorded in [False,True]:
            for compatible in [False,True]:
                with self.subTest(recorded=recorded,compatible=compatible):
                    root,env=self.fixture(AFTER_BOOT_DB_STATE='complete',PREVIOUS_CAPABILITY=CAPABILITY if compatible else '',ROLLBACK_HEALTH_FAIL='1')
                    first,_,first_starts=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
                    self.assertGreaterEqual(len(first_starts),1);self.assertEqual((root/'running').read_text(),'false')
                    self.assertEqual((root/'policy').read_text(),'no')
                    (root/'current-id').unlink();(root/'running').write_text('false')
                    journal=root/'app/.mission-restart-policy.json'
                    if not recorded and journal.exists():journal.unlink()
                    second,_,starts=self.next_attempt(root,env,DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',FAILURE_MODE='ERR',
                        ROLLBACK_HEALTH_FAIL='0',TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
                    self.assertNotEqual(second.returncode,0);self.assertEqual(len(starts),1)
                    current=(root/'current-id').read_text()
                    self.assertEqual(json.loads((root/'container-images.json').read_text())[current],'sha256:'+hashlib.sha256(env['TARGET_IMAGE'].encode()).hexdigest())
                    self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
                    self.assertIsNone(json.loads(journal.read_text())['restoreSource'])
                    third,_,starts=self.next_attempt(root,env,FAILURE_MODE='success',TARGET_IMAGE=REPOSITORY+'@sha256:'+'d'*64)
                    self.assertEqual(third.returncode,0);self.assertEqual(len(starts),1)
                    self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'unless-stopped')
                    self.assertFalse(journal.exists())
                    self.assertEqual(json.loads((root/'container-images.json').read_text())[(root/'current-id').read_text()],'sha256:'+hashlib.sha256(env['TARGET_IMAGE'].encode()).hexdigest())

    def failed_before_replacement(self):
        root,env=self.fixture(DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',FAILURE_MODE='after-plan-before-replacement')
        result,calls,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
        self.assertTrue((root/'before-replacement-interrupted').exists())
        self.assertTrue(any(c=='python3' and 'plan-replacement' in a for c,a in calls))
        self.assertFalse((root/'app/.mission-schema-state.json').exists())
        self.assertEqual((root/'current-id').read_text(),'app-container')
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        self.assertFalse(any(c=='docker' and a and a[0]=='start' for c,a in calls))
        journal=root/'app/.mission-restart-policy.json';saved=json.loads(journal.read_text())
        self.assertIn('currentReplacement',saved);self.assertIsNone(saved['currentReplacement'])
        identity=hashlib.sha256(b'app-container').hexdigest()
        self.assertEqual(saved['containerId'],identity);self.assertEqual(saved['restoreSource']['containerId'],identity)
        self.assertEqual(saved['preparedCurrent']['containerId'],identity)
        return root,env,journal

    # 교체 전 중단 뒤 같은 원본까지 제거된 경우만 세 전체 ID의 일치·실제 부재로 넘기고 missing-proof는 계속 거절한다.
    def test_pre_replacement_source_absence_requires_all_existing_id_proofs(self):
        for invalid in [None,'missing-proof','source-missing','prepared-missing','top-id','source-id','prepared-id','query-error']:
            with self.subTest(invalid=invalid):
                root,env,journal=self.failed_before_replacement()
                (root/'current-id').unlink()
                saved=json.loads(journal.read_text())
                if invalid=='missing-proof':saved.pop('currentReplacement')
                elif invalid=='source-missing':saved.pop('restoreSource')
                elif invalid=='prepared-missing':saved.pop('preparedCurrent')
                elif invalid=='top-id':saved['containerId']=None
                elif invalid=='source-id':saved['restoreSource']['containerId']='f'*64
                elif invalid=='prepared-id':saved['preparedCurrent']['containerId']='f'*64
                elif invalid=='query-error':env['EXACT_INVENTORY_FAIL']='1'
                journal.write_text(json.dumps(saved));before=journal.read_bytes();policy=(root/'policy').read_bytes()
                fixed=REPOSITORY+'@sha256:'+'c'*64
                result,calls,starts=self.next_attempt(root,env,FAILURE_MODE='success',TARGET_IMAGE=fixed)
                self.assertTrue(any(c=='python3' and 'find-forward-candidate' in a for c,a in calls))
                if invalid is None:
                    self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)
                    self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'unless-stopped')
                    self.assertEqual(json.loads((root/'container-images.json').read_text())[(root/'current-id').read_text()],'sha256:'+hashlib.sha256(fixed.encode()).hexdigest())
                    self.assertFalse(journal.exists())
                else:
                    self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[]);self.assert_no_app_mutations(calls)
                    self.assertEqual(journal.read_bytes(),before);self.assertEqual((root/'policy').read_bytes(),policy)
                    self.assertEqual((root/'running').read_text(),'false')
                    self.assertIn('조회' if invalid=='query-error' else '정확한 대상',result.stderr)

    # 실패본 부재는 기록된 전체 ID의 성공한 조회로만 인정하며 이름 변경·조회 오류·대상 불명은 우회하지 않는다.
    def test_absent_failure_requires_exact_inventory_and_valid_identity(self):
        for invalid in ['query-error','missing-id','missing-proof','renamed-present']:
            with self.subTest(invalid=invalid):
                root,env=self.fixture(AFTER_BOOT_DB_STATE='complete')
                first,_,starts=self.deploy(root,env);self.assertNotEqual(first.returncode,0);self.assertEqual(len(starts),1)
                current=(root/'current-id').read_text();(root/'current-id').unlink()
                journal=root/'app/.mission-restart-policy.json';saved=json.loads(journal.read_text())
                self.assertIsInstance(saved['restoreSource'],dict)
                if invalid=='query-error':env['EXACT_INVENTORY_FAIL']='1'
                elif invalid=='missing-id':
                    saved['currentReplacement'].pop('containerId');journal.write_text(json.dumps(saved))
                elif invalid=='missing-proof':
                    saved.pop('currentReplacement');journal.write_text(json.dumps(saved))
                else:
                    (root/'archived-ids.json').write_text(json.dumps([current]))
                    (root/'archived-running.json').write_text(json.dumps({current:'false'}))
                before=journal.read_bytes();policy=(root/'policy').read_bytes()
                result,calls,starts=self.next_attempt(root,env,DB_STATE='complete',FAILURE_MODE='success',TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
                self.assertTrue(any(c=='python3' and 'find-forward-candidate' in a for c,a in calls))
                self.assertEqual(journal.read_bytes(),before);self.assertEqual((root/'policy').read_bytes(),policy)
                self.assertEqual((root/'running').read_text(),'false');self.assert_no_app_mutations(calls)
                self.assertIn('조회' if invalid=='query-error' else '정확한 대상' if invalid in ('missing-id','missing-proof') else '존재하는 실패본',result.stderr)

    def incompatible_clone_failure(self,**changes):
        options=dict(CONTAINER_OWNER='ooga-app-migration/app',DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',
            ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7',PREVIOUS_DECLARED_RESTART='on-failure:7')
        options.update(changes);root,env=self.fixture(**options)
        result,calls,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),1)
        self.assertTrue((root/'clone-created.json').exists())
        clone=json.loads((root/'clone-created.json').read_text())
        self.assertEqual(clone['image'],'sha256:'+hashlib.sha256(env['PREVIOUS_IMAGE'].encode()).hexdigest())
        self.assertEqual(clone['owner'],'ooga-app-migration/app')
        self.assertTrue(any(c=='python3' and 'allow-rollback' in a for c,a in calls))
        self.assertFalse(any(c=='docker' and a and a[0]=='start' for c,a in calls))
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        return root,env,clone,calls

    # 볼륨 유무와 무관하게 비호환 복제본 제거 뒤 확인된 C0만 전진시키고 수정 후 다음 정상 배포까지 대조한다.
    def test_archived_source_forward_then_normal_deployment(self):
        for mounted in ['0','1']:
            with self.subTest(mounted=mounted):
                root,env,clone,calls=self.incompatible_clone_failure(MARKET_VOLUME_MOUNTED=mounted)
                self.assertFalse((root/'current-id').exists())
                clone_id=hashlib.sha256(clone['container'].encode()).hexdigest()
                self.assertTrue(any(c=='docker' and a==['rm','-f',clone_id] for c,a in calls))
                self.assertEqual(json.loads((root/'archived-ids.json').read_text()),['app-container'])
                self.assertEqual(json.loads((root/'archived-running.json').read_text())['app-container'],'false')
                journal=root/'app/.mission-restart-policy.json';before=json.loads(journal.read_text())
                self.assertEqual(before['restoreSource']['containerId'],hashlib.sha256(b'app-container').hexdigest())
                fixed=REPOSITORY+'@sha256:'+'c'*64
                result,calls,starts=self.next_attempt(root,env,FAILURE_MODE='success',TARGET_IMAGE=fixed,TARGET_DECLARED_RESTART='on-failure:3')
                self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)
                self.assertFalse(any(c=='docker' and a and a[0]=='start' for c,a in calls))
                self.assertIn('전진 전용',result.stderr)
                current=(root/'current-id').read_text()
                self.assertEqual(json.loads((root/'container-images.json').read_text())[current],'sha256:'+hashlib.sha256(fixed.encode()).hexdigest())
                self.assertEqual(json.loads((root/'container-owners.json').read_text())[current],'ooga-app-migration/app')
                self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'on-failure')
                self.assertEqual((root/'retries').read_text(),'3');self.assertFalse(journal.exists())
                self.assertEqual(json.loads((root/'archived-ids.json').read_text()),[])
                next_image=REPOSITORY+'@sha256:'+'d'*64
                result,calls,starts=self.next_attempt(root,env,PREVIOUS_IMAGE=fixed,PREVIOUS_LABELS=json.dumps({'com.oogachaka.mission-schema':CAPABILITY}),
                    PREVIOUS_DECLARED_RESTART='on-failure:3',TARGET_IMAGE=next_image,TARGET_DECLARED_RESTART='on-failure:4')
                self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)
                self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'on-failure')
                self.assertEqual((root/'retries').read_text(),'4');self.assertFalse(journal.exists())
                self.assertEqual(json.loads((root/'archived-ids.json').read_text()),[])
                self.assertEqual(json.loads((root/'container-images.json').read_text())[(root/'current-id').read_text()],'sha256:'+hashlib.sha256(next_image.encode()).hexdigest())

    # 잔존 복제본·다른 관리 주체·DB 및 정책 출처 불일치는 실제 실패 경로 뒤에도 무변경으로 거절한다.
    def test_archived_source_mismatch_and_clone_residue_block_before_mutation(self):
        for invalid in ['clone-residue','owner','image','database','source-policy']:
            with self.subTest(invalid=invalid):
                root,env,clone,_=self.incompatible_clone_failure(CLONE_REMOVE_FAIL='1' if invalid=='clone-residue' else '0')
                journal=root/'app/.mission-restart-policy.json';record=json.loads(journal.read_text())
                if invalid=='owner':env['FORCE_CURRENT_OWNER']='unrelated/app'
                elif invalid=='image':record['restoreSource']['imageId']='sha256:'+'f'*64
                elif invalid=='database':record['restoreSource']['databaseFingerprint']='f'*64
                elif invalid=='source-policy':record['restoreSource']['originalPolicy']={'Name':'no','MaximumRetryCount':7}
                if invalid!='clone-residue':journal.write_text(json.dumps(record))
                else:
                    self.assertTrue((root/'clone-remove-failed').exists());self.assertEqual((root/'current-id').read_text(),clone['container'])
                before=journal.read_bytes();policy=(root/'policy').read_bytes()
                images=(root/'container-images.json').read_bytes();archives=(root/'archived-ids.json').read_bytes()
                result,calls,starts=self.next_attempt(root,env,FAILURE_MODE='success',TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[]);self.assert_no_app_mutations(calls)
                self.assertEqual(journal.read_bytes(),before);self.assertEqual((root/'policy').read_bytes(),policy)
                self.assertEqual((root/'container-images.json').read_bytes(),images);self.assertEqual((root/'archived-ids.json').read_bytes(),archives)
                self.assertEqual((root/'running').read_text(),'false')
                reason={'clone-residue':'잔여 보관본','owner':'관리 대상','image':'정확한 대상','database':'정확한 대상','source-policy':'재시작 정책'}[invalid]
                self.assertIn(reason,result.stderr)

    # 복제 생성 실패와 다음 실패 뒤 수정본이 성공해도 검증된 C0는 삭제하지 않고 정확한 ID·근거와 수동 대조를 안내한다.
    def test_clone_creation_failure_retry_keeps_verified_archive_after_success(self):
        root,env=self.fixture(CONTAINER_OWNER='ooga-app-migration/app',DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',
            LEGACY_COPY_FAILURE='1',ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7',PREVIOUS_DECLARED_RESTART='on-failure:7')
        first,calls,starts=self.deploy(root,env)
        self.assertNotEqual(first.returncode,0);self.assertEqual(len(starts),1)
        self.assertTrue((root/'clone-create-failed').exists());self.assertFalse((root/'clone-created.json').exists())
        self.assertTrue(any(c=='curl' and any('/containers/create?' in v for v in a) for c,a in calls))
        self.assertEqual((root/'current-id').read_text(),'app-container')
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        self.assertFalse(any(c=='docker' and a and a[0]=='start' for c,a in calls))
        second,calls,starts=self.next_attempt(root,env,TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
        self.assertNotEqual(second.returncode,0);self.assertEqual(len(starts),1)
        self.assertNotEqual((root/'current-id').read_text(),'app-container')
        self.assertEqual(json.loads((root/'archived-ids.json').read_text()),['app-container'])
        self.assertEqual(json.loads((root/'archived-running.json').read_text())['app-container'],'false')
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        self.assertFalse(any(c=='docker' and a and a[0]=='start' for c,a in calls))
        journal=root/'app/.mission-restart-policy.json';source=json.loads(journal.read_text())['restoreSource']
        source_id=hashlib.sha256(b'app-container').hexdigest();self.assertEqual(source['containerId'],source_id)
        fixed=REPOSITORY+'@sha256:'+'d'*64
        third,calls,starts=self.next_attempt(root,env,FAILURE_MODE='success',TARGET_IMAGE=fixed,TARGET_DECLARED_RESTART='on-failure:3')
        self.assertEqual(third.returncode,0);self.assertEqual(len(starts),1)
        self.assertTrue(any(c=='python3' and 'retained-archive' in a for c,a in calls))
        self.assertFalse(any(c=='docker' and a and a[0]=='rm' and a[-1] in ('app-container',source_id) for c,a in calls))
        self.assertFalse(any(c=='docker' and a and a[0]=='start' for c,a in calls))
        self.assertIn(source_id,third.stderr);self.assertIn('다음 배포 전',third.stderr);self.assertIn('수동 대조',third.stderr)
        self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'on-failure')
        self.assertEqual((root/'retries').read_text(),'3')
        self.assertEqual(json.loads((root/'container-images.json').read_text())[(root/'current-id').read_text()],'sha256:'+hashlib.sha256(fixed.encode()).hexdigest())
        self.assertEqual(json.loads((root/'archived-ids.json').read_text()),['app-container'])
        self.assertEqual(json.loads((root/'archived-running.json').read_text())['app-container'],'false')
        records=list((root/'app').glob('.deploy.*/previous/restart-policy-evidence.json'))
        self.assertEqual(len(records),1);self.assertEqual(json.loads(records[0].read_text())['restoreSource'],source)
        self.assertEqual(records[0].stat().st_mode & 0o777,0o600);self.assertFalse(journal.exists())
        policy=(root/'policy').read_bytes();current=(root/'current-id').read_text()
        fourth,calls,starts=self.next_attempt(root,env,PREVIOUS_IMAGE=fixed,PREVIOUS_LABELS=json.dumps({'com.oogachaka.mission-schema':CAPABILITY}),
            PREVIOUS_DECLARED_RESTART='on-failure:3',TARGET_IMAGE=REPOSITORY+'@sha256:'+'e'*64)
        self.assertNotEqual(fourth.returncode,0);self.assertEqual(starts,[]);self.assert_no_app_mutations(calls)
        self.assertEqual((root/'current-id').read_text(),current);self.assertEqual((root/'running').read_text(),'true')
        self.assertEqual((root/'policy').read_bytes(),policy);self.assertIn('잔여 보관본',fourth.stderr)

    # 실패본과 맞는 설정 파일이 있어도 복귀 원본 증거가 없으면 이전 실패 이미지를 먼저 기동하지 않는다.
    def test_stopped_failed_image_is_not_promoted_by_settings_files(self):
        root,env=self.fixture(HAS_APP='0',MISSING_PREVIOUS_FILES='docker-compose.yml,.env,.env.runtime',
            AFTER_BOOT_DB_STATE='complete')
        first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
        (root/'app/docker-compose.yml').write_bytes((ROOT/'docker-compose.yml').read_bytes())
        (root/'app/.env').write_text('APP_IMAGE='+env['TARGET_IMAGE']+'\nAPP_PROFILE=dev\n')
        (root/'app/.env.runtime').write_text(RUNTIME)
        result,_,starts=self.next_attempt(root,env,DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',FAILURE_MODE='ERR',
            TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
        self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),1)
        self.assertEqual((root/'running').read_text(),'false')
        self.assertIsNone(json.loads((root/'app/.mission-restart-policy.json').read_text())['restoreSource'])

    # 설정만 남은 재설치가 재사용으로 다시 실패해도 현재 근거·원래 정책을 잃지 않고 고친 이미지로 전진한다.
    def test_settings_only_reinstall_reuse_failure_preserves_current_evidence(self):
        root,env=self.fixture(HAS_APP='0',AFTER_BOOT_DB_STATE='complete',TARGET_DECLARED_RESTART='on-failure:7')
        first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
        journal=root/'app/.mission-restart-policy.json'
        first_record=json.loads(journal.read_text());evidence=first_record['currentReplacement']
        self.assertTrue((root/'app/docker-compose.yml').exists());self.assertTrue((root/'app/.env.runtime').exists())
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        second,_,starts=self.next_attempt(root,env,DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',REUSE_CONTAINER='1',
            TARGET_DECLARED_RESTART='on-failure:7')
        self.assertNotEqual(second.returncode,0);self.assertEqual(len(starts),1)
        second_record=json.loads(journal.read_text())
        self.assertEqual(second_record['currentReplacement'],evidence)
        self.assertEqual(second_record['originalPolicy'],{'Name':'on-failure','MaximumRetryCount':7})
        self.assertIsNone(second_record['restoreSource']);self.assertEqual(hashlib.sha256((root/'current-id').read_text().encode()).hexdigest(),evidence['containerId'])
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        fixed=REPOSITORY+'@sha256:'+'c'*64
        third,_,starts=self.next_attempt(root,env,FAILURE_MODE='success',REUSE_CONTAINER='0',TARGET_IMAGE=fixed,TARGET_DECLARED_RESTART='on-failure:3')
        self.assertEqual(third.returncode,0);self.assertEqual(len(starts),1)
        self.assertEqual((root/'running').read_text(),'true')
        self.assertEqual((root/'policy').read_text(),'on-failure');self.assertEqual((root/'retries').read_text(),'3')
        images=json.loads((root/'container-images.json').read_text())
        self.assertEqual(images[(root/'current-id').read_text()],'sha256:'+hashlib.sha256(fixed.encode()).hexdigest())
        self.assertFalse(journal.exists());self.assertTrue((root/'app/.mission-schema-state.json').exists())

    # 계획 뒤 교체 전 중단은 다음 이미지의 계획으로 현재 근거와 정책을 덮지 않는다.
    def test_plan_interruption_preserves_confirmed_current_container(self):
        root,env=self.fixture(HAS_APP='0',AFTER_BOOT_DB_STATE='complete',TARGET_DECLARED_RESTART='on-failure:7')
        first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
        journal=root/'app/.mission-restart-policy.json';evidence=json.loads(journal.read_text())['currentReplacement']
        planned=REPOSITORY+'@sha256:'+'c'*64
        second,_,starts=self.next_attempt(root,env,DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',
            FAILURE_MODE='after-plan-before-replacement',TARGET_IMAGE=planned,TARGET_DECLARED_RESTART='on-failure:3')
        self.assertNotEqual(second.returncode,0);self.assertEqual(starts,[])
        saved=json.loads(journal.read_text());self.assertEqual(saved['currentReplacement'],evidence)
        self.assertNotEqual(saved['replacement']['imageId'],evidence['imageId'])
        self.assertEqual(saved['originalPolicy'],{'Name':'on-failure','MaximumRetryCount':7})
        self.assertIsNone(saved['restoreSource']);self.assertEqual(hashlib.sha256((root/'current-id').read_text().encode()).hexdigest(),evidence['containerId'])
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        fixed=REPOSITORY+'@sha256:'+'d'*64
        third,_,starts=self.next_attempt(root,env,FAILURE_MODE='success',TARGET_IMAGE=fixed)
        self.assertEqual(third.returncode,0);self.assertEqual(len(starts),1)
        self.assertEqual((root/'running').read_text(),'true')
        self.assertEqual((root/'policy').read_text(),'on-failure');self.assertEqual((root/'retries').read_text(),'3')
        images=json.loads((root/'container-images.json').read_text())
        self.assertEqual(images[(root/'current-id').read_text()],'sha256:'+hashlib.sha256(fixed.encode()).hexdigest())
        self.assertFalse(journal.exists());self.assertTrue((root/'app/.mission-schema-state.json').exists())

    # 허용된 복귀 앱의 정상 확인 뒤 정책 보정·기록 정리만 실패해도 정상 앱을 다시 멈추지 않는다.
    def test_healthy_rollback_survives_policy_or_journal_failure(self):
        for option in ['RESTART_ADJUST_FAIL','FINISH_RESTART_FAIL']:
            with self.subTest(option=option):
                root,env=self.fixture(AFTER_BOOT_DB_STATE='complete',PREVIOUS_CAPABILITY=CAPABILITY,
                    ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7',PREVIOUS_DECLARED_RESTART='on-failure:7',**{option:'1'})
                result,_,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),2)
                self.assertEqual((root/'running').read_text(),'true')
                calls=[json.loads(line) for line in (root/'calls.jsonl').read_text().splitlines()]
                last_start=max(i for i,(c,a) in enumerate(calls) if c=='docker' and a and a[0]=='compose' and 'up' in a)
                self.assertFalse(any(c=='docker' and a and a[0]=='stop' for c,a in calls[last_start+1:]))
                self.assertTrue(any((root/'app').glob('.deploy.*/previous')))
                self.assertTrue((root/'app/.mission-restart-policy.json').exists())
                self.assertIn('수동',result.stderr)

    # 오래 걸린 계획 작성은 최종 감사 전이며 표식 후 감사가 만료되면 실제 기동을 막는다.
    def test_final_start_check_runs_after_plan_and_rejects_expired_audit(self):
        for expired in [False,True]:
            with self.subTest(expired=expired):
                root,env=self.fixture(HAS_APP='0',FAILURE_MODE='success',AFTER_BOOT_DB_STATE='complete',
                    PLAN_TAKES_LONG='1',EXPIRE_BEFORE_START='1' if expired else '0')
                result,calls,starts=self.deploy(root,env)
                self.assertEqual(result.returncode==0,not expired)
                self.assertEqual(len(starts),0 if expired else 1)
                commands=[a for c,a in calls if c=='python3' and a and a[0].endswith('deployment-schema-guard.py')]
                plan=next(i for i,a in enumerate(commands) if 'plan-replacement' in a)
                audit=next(i for i,a in enumerate(commands) if 'audit' in a and '--preflight' not in a)
                check=next(i for i,a in enumerate(commands) if 'confirm-start' in a)
                self.assertLess(plan,audit);self.assertLess(audit,check)
                if expired:self.assertFalse((root/'current-id').exists())
                else:
                    created=json.loads((root/'created.json').read_text())[(root/'current-id').read_text()]
                    self.assertRegex(created,r'\.\d{9}Z$')

    # 계획 이후 선택 범위에 출처 불명의 앱이 추가되면 실제 기동과 무관한 앱 조작 전에 중단한다.
    def test_unknown_compose_selection_before_start_is_unchanged(self):
        root,env=self.fixture(HAS_APP='0',FAILURE_MODE='success',AFTER_BOOT_DB_STATE='complete',UNKNOWN_SCOPE_AFTER_PLAN='1')
        result,calls,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
        unknown=hashlib.sha256(b'unknown-app').hexdigest()
        self.assertFalse(any(c=='docker' and a and a[0] in ('stop','update','rm','start') and unknown in a for c,a in calls))
        self.assertTrue(any((root/'app').glob('.deploy.*/previous')))

    # 복귀 이미지 검사 중 31초가 지나거나 정지가 풀리면 두 감사가 있어도 이전 앱을 기동하지 않는다.
    def test_rollback_rechecks_both_audit_starts_and_quiescence(self):
        for option in ['DELAY_PREVIOUS_AUDIT','STOP_RELEASE_AFTER_PREVIOUS']:
            with self.subTest(option=option):
                root,env=self.fixture(DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',ACCOUNT_V14='1',
                    PREVIOUS_CAPABILITY=CAPABILITY,TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1',
                    TIMELINE_POSSIBLE='1',AFTER_BOOT_TIMELINE_APPLIED='1',TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1',
                    PREVIOUS_TIMELINE_CAPABILITY='mission-text-timeline-v1',PREVIOUS_TIMELINE_RESOURCE='1',
                    GUARD_FAKE_CLOCK='1',**{option:'1'})
                result,_,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),1)
                self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
                probes=[json.loads(line) for line in (root/'probe-observations.jsonl').read_text().splitlines()]
                self.assertTrue(any(probe['image']==env['PREVIOUS_IMAGE'] for probe in probes))

    # 앱 선택 결과가 비거나 무관한 추가 컨테이너가 있으면 성공 처리하지 않고 무관한 앱을 조작하지 않는다.
    def test_unproven_compose_result_is_rejected_without_touching_unknown_app(self):
        for mode in ['missing','unknown-extra']:
            with self.subTest(mode=mode):
                root,env=self.fixture(HAS_APP='0',FAILURE_MODE='success',AFTER_BOOT_DB_STATE='complete',RESULT_MODE=mode)
                result,calls,_=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0)
                self.assertFalse(any(c=='docker' and a and a[0] in ('stop','update','rm') and any(v in a for v in ['unknown-app',hashlib.sha256(b'unknown-app').hexdigest()]) for c,a in calls))
                self.assertTrue(any((root/'app').glob('.deploy.*/previous')))

    # 이름이 바뀌거나 중복 기동한 과거 실패본도 이 실행의 확인된 ID·이미지·설정에 한해서만 중지한다.
    def test_known_archived_or_duplicate_failed_app_is_stopped_by_proven_identity(self):
        for mode in ['renamed-known','known-extra']:
            with self.subTest(mode=mode):
                root,env=self.fixture(HAS_APP='0',AFTER_BOOT_DB_STATE='complete')
                first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
                old=(root/'current-id').read_text()
                options={'DB_STATE':'complete','AFTER_BOOT_DB_STATE':'complete','FAILURE_MODE':'success','RESULT_MODE':mode}
                if mode=='renamed-known':options['REUSE_CONTAINER']='1'
                else:options['TARGET_IMAGE']=REPOSITORY+'@sha256:'+'c'*64
                result,calls,_=self.next_attempt(root,env,**options)
                self.assertNotEqual(result.returncode,0)
                self.assertTrue(any(c=='docker' and a and a[0]=='stop' and a[-1]==hashlib.sha256(old.encode()).hexdigest() for c,a in calls))
                self.assertEqual(json.loads((root/'archived-running.json').read_text()).get(old),'false')
                self.assertTrue(any((root/'app').glob('.deploy.*/previous')))

    # 이전 설정 없는 첫 실패본도 프로젝트를 바꾸거나 보관 이름으로 숨기지 않고 두 번 실패 후 같은 범위에서 전진한다.
    def test_fresh_two_failures_then_success_stays_in_same_project(self):
        root,env=self.fixture(HAS_APP='0',MISSING_PREVIOUS_FILES='docker-compose.yml,.env,.env.runtime',
            DB_STATE='fresh',AFTER_BOOT_DB_STATE='complete',TARGET_DECLARED_RESTART='on-failure:7')
        first,_,starts=self.deploy(root,env)
        self.assertNotEqual(first.returncode,0);self.assertEqual(len(starts),1)
        first_id=(root/'current-id').read_text()
        self.assertEqual(json.loads((root/'container-owners.json').read_text())[first_id],'app/app')
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        second_image=REPOSITORY+'@sha256:'+'c'*64
        second,calls,starts=self.next_attempt(root,env,DB_STATE='complete',FAILURE_MODE='ERR',TARGET_IMAGE=second_image)
        self.assertNotEqual(second.returncode,0);self.assertEqual(len(starts),1)
        second_id=(root/'current-id').read_text();self.assertNotEqual(first_id,second_id)
        self.assertEqual(json.loads((root/'container-owners.json').read_text())[second_id],'app/app')
        self.assertFalse(any(c=='docker' and a and a[0]=='rename' for c,a in calls))
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        journal=root/'app/.mission-restart-policy.json';record=json.loads(journal.read_text())
        self.assertIsNone(record['restoreSource']);self.assertEqual(record['targetProject'],'app')
        self.assertEqual(record['currentReplacement']['imageId'],'sha256:'+hashlib.sha256(second_image.encode()).hexdigest())
        fixed=REPOSITORY+'@sha256:'+'d'*64
        third,calls,starts=self.next_attempt(root,env,DB_STATE='complete',FAILURE_MODE='success',TARGET_IMAGE=fixed,TARGET_DECLARED_RESTART='on-failure:3')
        self.assertEqual(third.returncode,0);self.assertEqual(len(starts),1)
        current=(root/'current-id').read_text()
        self.assertEqual(json.loads((root/'container-owners.json').read_text())[current],'app/app')
        self.assertEqual(json.loads((root/'container-images.json').read_text())[current],'sha256:'+hashlib.sha256(fixed.encode()).hexdigest())
        self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'on-failure')
        self.assertEqual((root/'retries').read_text(),'3');self.assertFalse(journal.exists())
        self.assertFalse(any(c=='docker' and a and a[0]=='rename' for c,a in calls))

    # 계획 직후 보관 이름으로 바뀐 실패본에서 중단돼도 출처가 같은 ID만 발견해 세 번째 시도에서 전진한다.
    def test_archived_first_failure_and_plan_interruption_then_success(self):
        root,env=self.fixture(HAS_APP='0',MISSING_PREVIOUS_FILES='docker-compose.yml,.env,.env.runtime',
            DB_STATE='fresh',AFTER_BOOT_DB_STATE='complete',TARGET_DECLARED_RESTART='on-failure:7')
        first,_,starts=self.deploy(root,env);self.assertNotEqual(first.returncode,0);self.assertEqual(len(starts),1)
        journal=root/'app/.mission-restart-policy.json';proof=json.loads(journal.read_text())['currentReplacement']
        second,calls,starts=self.next_attempt(root,env,DB_STATE='complete',FAILURE_MODE='archive-after-plan',TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
        self.assertNotEqual(second.returncode,0);self.assertEqual(starts,[])
        self.assertTrue((root/'plan-archive-interrupted').exists());self.assertFalse((root/'current-id').exists())
        self.assertEqual(json.loads(journal.read_text())['currentReplacement'],proof)
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        self.assertTrue(any(c=='python3' and 'plan-replacement' in a for c,a in calls))
        fixed=REPOSITORY+'@sha256:'+'d'*64
        third,calls,starts=self.next_attempt(root,env,FAILURE_MODE='success',TARGET_IMAGE=fixed)
        self.assertEqual(third.returncode,0);self.assertEqual(len(starts),1)
        self.assertTrue(any(c=='python3' and 'find-forward-candidate' in a for c,a in calls))
        restored=[a for c,a in calls if c=='docker' and a and a[0]=='rename']
        self.assertEqual(len(restored),1);self.assertEqual(restored[0][-1],'oogachaka-app')
        current=(root/'current-id').read_text()
        self.assertEqual(json.loads((root/'container-owners.json').read_text())[current],'app/app')
        self.assertEqual(json.loads((root/'container-images.json').read_text())[current],'sha256:'+hashlib.sha256(fixed.encode()).hexdigest())
        self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'on-failure')
        self.assertEqual((root/'retries').read_text(),'7');self.assertFalse(journal.exists())

    # 보관본 정리 실패가 남긴 미등록 ID는 다음 정상 앱의 정책 변경·정지 전에 걸러 낸다.
    def test_leftover_archive_blocks_next_attempt_before_stopping_healthy_app(self):
        root,env=self.fixture(CONTAINER_OWNER='ooga-app-migration/app',DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',
            FAILURE_MODE='success',PREVIOUS_CAPABILITY=CAPABILITY,ARCHIVE_CLEANUP_FAIL='1')
        first,_,starts=self.deploy(root,env);self.assertEqual(first.returncode,0);self.assertEqual(len(starts),1)
        self.assertTrue((root/'archive-cleanup-failed').exists())
        self.assertTrue(any((root/'app').glob('.deploy.*/previous')))
        current=(root/'current-id').read_text();policy=(root/'policy').read_bytes()
        second,calls,starts=self.next_attempt(root,env,DB_STATE='complete',TARGET_IMAGE=REPOSITORY+'@sha256:'+'c'*64)
        self.assertNotEqual(second.returncode,0);self.assertEqual(starts,[])
        self.assertEqual((root/'current-id').read_text(),current);self.assertEqual((root/'running').read_text(),'true')
        self.assertEqual((root/'policy').read_bytes(),policy)
        self.assert_no_app_mutations(calls)
        self.assertIn('보관본',second.stderr)

    # migration 소속의 확인된 기존 앱은 이름 변경 전 실패에도 원본 그대로 기동하고 정책·횟수를 복원한다.
    def test_migration_owner_rename_failure_restores_same_proven_app(self):
        root,env=self.fixture(CONTAINER_OWNER='ooga-app-migration/app',DB_STATE='complete',FAILURE_MODE='success',RENAME_FAIL='1',
            PREVIOUS_CAPABILITY=CAPABILITY,ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7',PREVIOUS_DECLARED_RESTART='on-failure:7')
        result,calls,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
        self.assertTrue((root/'rename-failed').exists());self.assertFalse((root/'starts').exists())
        self.assertEqual(sum(c=='docker' and bool(a) and a[0]=='start' for c,a in calls),1)
        self.assertEqual((root/'current-id').read_text(),'app-container')
        self.assertEqual(json.loads((root/'container-images.json').read_text())['app-container'],'sha256:'+hashlib.sha256(env['PREVIOUS_IMAGE'].encode()).hexdigest())
        self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'on-failure')
        self.assertEqual((root/'retries').read_text(),'7')
        root,env=self.fixture(CONTAINER_OWNER='unrelated/app',DB_STATE='complete',RENAME_FAIL='1')
        images_before=(root/'container-images.json').read_bytes();policy_before=(root/'policy').read_bytes()
        result,calls,starts=self.deploy(root,env)
        self.assertFalse((root/'starts').exists());self.assertEqual((root/'container-images.json').read_bytes(),images_before)
        self.assertEqual((root/'policy').read_bytes(),policy_before)
        self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
        self.assertFalse((root/'rename-failed').exists())
        self.assert_no_app_mutations(calls)
        self.assertEqual((root/'running').read_text(),'true')

    # 앱 부재는 빈 정지 목록으로 통과하지만 기존 앱의 빈 목록·조회 오류는 정지 성공이나 기동 허가가 아니다.
    def test_empty_installation_and_unverified_stopped_list_are_distinct(self):
        root,env=self.fixture(HAS_APP='0',DB_STATE='fresh',AFTER_BOOT_DB_STATE='complete',FAILURE_MODE='success')
        result,_,starts=self.deploy(root,env);self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)
        self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'unless-stopped')
        marker=json.loads((root/'app/.mission-schema-state.json').read_text());self.assertEqual(marker['phase'],'attempted')
        self.assertFalse((root/'app/.mission-restart-policy.json').exists())
        for option in ['MANAGED_IDS_EMPTY','MANAGED_IDS_FAIL']:
            with self.subTest(option=option):
                root,env=self.fixture(DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',FAILURE_MODE='success',**{option:'1'})
                result,calls,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
                self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
                self.assertIn('외부',result.stderr)

    # 구형 Bash 경로가 명시된 실행에서만 3.2~4.3의 nounset 빈 배열 경계를 실제 모의로 대조한다.
    def test_legacy_bash_empty_array_installation(self):
        paths=os.environ.get('PR34_LEGACY_BASHES','').split(os.pathsep)
        if not any(paths):self.skipTest('Bash 3.2~4.3 실행 경로가 별도로 필요함')
        for shell in filter(None,paths):
            with self.subTest(shell=shell):
                version=subprocess.run([shell,'--version'],capture_output=True,text=True,check=True)
                self.assertRegex(version.stdout,r'version (3\.2|4\.[0-3])\.')
                root,env=self.fixture(HAS_APP='0',DB_STATE='fresh',AFTER_BOOT_DB_STATE='complete',FAILURE_MODE='success',DEPLOY_BASH=shell)
                result,_,starts=self.deploy(root,env);self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)
                self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'unless-stopped')
                self.assertTrue((root/'app/.mission-schema-state.json').exists())
                self.assertFalse((root/'app/.mission-restart-policy.json').exists())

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
            audits=[i for i,(c,a) in enumerate(calls) if c=='docker' and 'run' in a]
            self.assertGreaterEqual(sum(index<stopped for index in audits),2)
            self.assertTrue(any(index>stopped for index in audits))
            record=json.loads((root/'app/.mission-schema-state.json').read_text());self.assertEqual(record['epoch'],CAPABILITY)

    # 실제 이관 전 실패만 구버전 복귀를 허용하고 감사 부재나 대상 불일치는 기동하지 않는다.
    def test_pre_migration_failure_and_unknown_target(self):
        root,env=self.fixture(FAILURE_MODE='before-migration');result,_,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),1)
        root,env=self.fixture(TARGET_MISMATCH='1');_,_,starts=self.deploy(root,env);self.assertEqual(starts,[])

    # 미션 정책 단독·부분 DDL·확인 불가와 재시작 정책 해제 실패는 이관용 앱도 기동하지 않는다.
    def test_partial_schema_and_restart_policy_failure_block_boot(self):
        for options in [{'DB_STATE':'partial'},{'DB_STATE':'v13-only'},{'POLICY_CHANGE_IGNORED':'1'},{'CONTAINER_OWNER':'legacy/manual','DB_STATE':'partial'}]:
            root,env=self.fixture(**options);result,_,starts=self.deploy(root,env)
            self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])

    # 누락·미지원·접속 실패와 미션 정책 단독은 정지·정책 변경 전에 차단한다. 프로브 자체 입력 검사는 별도 시험한다.
    def test_read_only_preflight_failure_preserves_existing_app(self):
        cases=[{'RUNTIME':RUNTIME.replace('SPRING_FLYWAY_USER=fixture\n','')},
               {'PROBE_FAILURE':'1'}, {'DB_STATE':'v13-only'}, {'TARGET_MISMATCH':'1'}]
        for options in cases:
            with self.subTest(options=options):
                root,env=self.fixture(ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7',**options)
                result,calls,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
                self.assertFalse(any(c=='docker' and a and a[0] in ('update','stop') for c,a in calls))
                self.assertEqual((root/'policy').read_text(),'on-failure');self.assertEqual((root/'retries').read_text(),'7')
                self.assertEqual((root/'running').read_text(),'true')

    # 두 감사 사이 상태가 달라지면 이관용 앱은 시작하지 않고 미확인 복귀도 차단한다.
    def test_state_change_between_preflight_and_migration_blocks(self):
        root,env=self.fixture(AFTER_STOP_DB_STATE='v13-only')
        result,_,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
        self.assertEqual((root/'policy').read_text(),'no');self.assertEqual((root/'running').read_text(),'false')

    # 정지 전 자료는 같은 실행의 비교에만 쓰므로 경과 시간이 길어도 새 감사가 유효하면 진행한다.
    def test_preflight_age_does_not_expire_same_run_comparison(self):
        root,env=self.fixture(PREFLIGHT_AGE='31',FAILURE_MODE='success')
        result,_,starts=self.deploy(root,env)
        self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)

    # 다른 실행 자료·대상 변경은 비교에서 차단하고 기동 승인용 새 감사의 만료도 계속 거절한다.
    def test_comparison_identity_and_fresh_audit_expiration(self):
        for options in [{'OTHER_PREFLIGHT_RUN':'1'},{'AFTER_STOP_TARGET_CHANGED':'1'},{'FRESH_AUDIT_EXPIRED':'1'}]:
            with self.subTest(options=options):
                root,env=self.fixture(FAILURE_MODE='success',**options)
                result,_,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])

    # 외부 볼륨의 첫 준비가 프로브보다 앞서며 기존 파일은 보존하고 준비 실패는 기존 앱을 건드리지 않는다.
    def test_photo_volume_prepared_before_first_use_without_data_loss(self):
        for existing in [False,True]:
            root,env=self.fixture(VOLUME_EXISTS='1' if existing else '0',FAILURE_MODE='success')
            result,calls,starts=self.deploy(root,env)
            self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)
            self.assertEqual((root/'volume-data').read_text(),'existing-image-bytes' if existing else 'prepared-empty')
            prepared=next(i for i,(c,a) in enumerate(calls) if c=='docker' and a[:2]==['volume','create'])
            first_use=next(i for i,(c,a) in enumerate(calls) if c=='docker' and a and a[0]=='compose' and 'run' in a)
            self.assertLess(prepared,first_use)
        root,env=self.fixture(VOLUME_PREPARE_FAIL='1')
        result,calls,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
        self.assertFalse(any(c=='docker' and a and a[0] in ('update','stop') for c,a in calls))

    # 사진 복제 복구 실패 보고는 유지하되 허용된 보관 원본이 정상 기동하면 원래 정책을 되돌린다.
    def test_healthy_legacy_fallback_restores_policy_despite_copy_failure(self):
        for healthy in [True,False]:
            with self.subTest(healthy=healthy):
                root,env=self.fixture(CONTAINER_OWNER='ooga-app-migration/app',LEGACY_COPY_FAILURE='1',
                    LEGACY_START_FAIL='0' if healthy else '1',DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',
                    PREVIOUS_CAPABILITY=CAPABILITY,ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7')
                result,calls,_=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0)
                self.assertTrue(any(c=='docker' and a and a[0]=='start' for c,a in calls))
                self.assertEqual((root/'running').read_text(),'true' if healthy else 'false')
                self.assertEqual((root/'policy').read_text(),'on-failure' if healthy else 'no')
                self.assertEqual((root/'retries').read_text(),'7' if healthy else '0')

    # 다른 프로젝트의 수동 설치는 알려진 이전 배포 주체로 간주하지 않고 앱·정책을 그대로 둔다.
    def test_unknown_manual_installation_requires_handover(self):
        root,env=self.fixture(CONTAINER_OWNER='legacy/manual',LEGACY_COPY_FAILURE='1',DB_STATE='complete')
        result,calls,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
        self.assertFalse(any(c=='docker' and a and a[0] in ('stop','update','start') for c,a in calls))
        self.assertEqual((root/'running').read_text(),'true')

    # 같은 이미지·설정의 정상 재배포에서 기존 컨테이너를 재사용해도 새 설정의 재시작 정책을 복원한다.
    def test_successful_redeployment_reusing_container_enables_declared_policy(self):
        root,env=self.fixture(FAILURE_MODE='success',REUSE_CONTAINER='1',PREVIOUS_IMAGE=IMAGE)
        result,_,starts=self.deploy(root,env)
        self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)
        self.assertEqual((root/'policy').read_text(),'unless-stopped')
        self.assertEqual((root/'retries').read_text(),'0')

    # 정상 확인 뒤 정책 보정·기록 정리만 실패하면 새 앱과 백업을 유지하고 배포 실패를 알린다.
    def test_policy_adjustment_failure_after_health_preserves_app_and_backup(self):
        for reuse in [False,True]:
            for failure in ['RESTART_ADJUST_FAIL','FINISH_RESTART_FAIL']:
                with self.subTest(reuse=reuse,failure=failure):
                    options={'FAILURE_MODE':'success',failure:'1'}
                    if reuse:options.update(REUSE_CONTAINER='1',PREVIOUS_IMAGE=IMAGE)
                    root,env=self.fixture(**options);result,calls,starts=self.deploy(root,env)
                    self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),1)
                    self.assertEqual((root/'running').read_text(),'true')
                    started=next(i for i,(c,a) in enumerate(calls) if c=='docker' and a and a[0]=='compose' and 'up' in a)
                    self.assertFalse(any(c=='docker' and a and a[0]=='stop' for c,a in calls[started+1:]))
                    self.assertTrue(any((root/'app').glob('.deploy.*/previous')))
                    self.assertTrue((root/'app/.mission-restart-policy.json').exists())
                    self.assertIn('정상 앱은 유지합니다',result.stderr)
                    self.assertIn('수동 확인',result.stderr)

    # 이전 배포 표식은 이번 실행의 비교 완화 근거가 아니며 현재 실행의 정상 이관 후 복귀만 완화한다.
    def test_only_current_deployment_marker_allows_recovery_state_change(self):
        for changed in [False,True]:
            with self.subTest(previousMarkerOnly=True,changed=changed):
                root,env=self.fixture(DB_STATE='complete',FAILURE_MODE='before-migration',
                    AFTER_COPY_FAILURE_ACCOUNT_V14='1' if changed else '0',
                    TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_CAPABILITY=CAPABILITY,
                    PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1')
                import hashlib
                url='jdbc:mysql://db.invalid/example'
                fingerprint=hashlib.sha256('\0'.join([url,'fixture',url,'fixture']).encode()).hexdigest()
                marker=root/'app/.mission-schema-state.json'
                marker.write_text(json.dumps({'format':2,'epoch':CAPABILITY,'phase':'attempted',
                    'accountBoundary':False,'databaseFingerprint':'c'*64,'configurationFingerprint':fingerprint,
                    'deploymentId':'previous-deployment'}));marker.chmod(0o600)
                result,calls,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),0 if changed else 1)
                self.assertFalse(any(c=='python3' and 'mark' in a for c,a in calls))
        root,env=self.fixture(DB_STATE='pre-v13',AFTER_BOOT_DB_STATE='complete',ACCOUNT_POSSIBLE='1',
            AFTER_BOOT_ACCOUNT_V14='1',TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',
            PREVIOUS_CAPABILITY=CAPABILITY,PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1')
        result,_,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),2)

    # 허용 복귀에만 기존 정책과 최대 재시도 횟수를 정확히 되돌린다.
    def test_restart_policy_restored_only_for_allowed_rollback(self):
        for allowed in [True,False]:
            root,env=self.fixture(DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',ACCOUNT_V14='1',
                TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_CAPABILITY=CAPABILITY,
                PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1' if allowed else '',
                ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7')
            result,_,starts=self.deploy(root,env)
            self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),2 if allowed else 1)
            self.assertEqual((root/'policy').read_text(),'on-failure' if allowed else 'no')
            self.assertEqual((root/'retries').read_text(),'7' if allowed else '0')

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

    # V14 포함 대상의 누락·오기 키·잘못된 값은 이미지 정보로 판별해 기존 앱을 멈추기 전에 거절한다.
    def test_account_image_contract_rejects_before_quiescence(self):
        for key,value in [('com.ject.oogachaka.account-policy',''),('com.oogachaka.account-policy','withdrawal-v1'),('com.ject.oogachaka.account-policy','wrong-policy')]:
            with self.subTest(key=key,value=value):
                root,env=self.fixture(DB_STATE='complete',ACCOUNT_POSSIBLE='1',TARGET_ACCOUNT_KEY=key,TARGET_ACCOUNT_CAPABILITY=value)
                result,calls,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
                self.assertFalse(any(c=='docker' and a and a[0]=='stop' for c,a in calls))

    # 복구 대상에 오기 키만 있어도 허용하지 않으며 원래 실행 기록은 유지한다.
    def test_misspelled_previous_label_is_not_an_alias(self):
        root,env=self.fixture(DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',ACCOUNT_V14='1',
            TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_CAPABILITY=CAPABILITY,
            PREVIOUS_ACCOUNT_KEY='com.oogachaka.account-policy',PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1')
        _,_,starts=self.deploy(root,env);self.assertEqual(len(starts),1)

    # 구버전 묶음이나 잘못된 대상 이미지 라벨은 최초 앱 중단 전에 막는다.
    def test_wrong_mission_label_blocks_before_quiescence(self):
        root,env=self.fixture(TARGET_CAPABILITY='mission-policy-v1');_,calls,starts=self.deploy(root,env)
        self.assertEqual(starts,[])
        self.assertFalse(any(c=='docker' and a and a[0]=='stop' for c,a in calls))

    # 기존 설치의 파일·실제 주입 대상 근거가 없으면 정지 전에 거절하며 빈 서버와 구분한다.
    def test_existing_installation_requires_proven_recovery_before_quiescence(self):
        cases=[{'MISSING_PREVIOUS_FILES':'docker-compose.yml'}, {'MISSING_PREVIOUS_FILES':'.env.runtime'},
               {'MISSING_PREVIOUS_FILES':'.env'}, {'PREVIOUS_TARGET_MISMATCH':'1'},
               {'PREVIOUS_RUNTIME':RUNTIME.replace('/example','/another')},
               {'CONTAINER_RUNTIME':RUNTIME.replace('/example','/another')}]
        for options in cases:
            with self.subTest(options=options):
                root,env=self.fixture(**options);result,calls,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
                self.assertFalse(any(c=='docker' and a and a[0] in ('update','stop') for c,a in calls))
                self.assertEqual((root/'running').read_text(),'true')
        root,env=self.fixture(HAS_APP='0',MISSING_PREVIOUS_FILES='docker-compose.yml,.env.runtime',FAILURE_MODE='success')
        result,_,starts=self.deploy(root,env);self.assertEqual(result.returncode,0);self.assertEqual(len(starts),1)

    # 승인된 표식 보관 뒤 재시도해도 임시 no를 원래 정책으로 오인하지 않고 최대 횟수와 의도한 no를 보존한다.
    def test_retry_after_marker_archive_preserves_original_restart_intent(self):
        for name,retries in [('unless-stopped','0'),('on-failure','7'),('no','0')]:
            with self.subTest(name=name,retries=retries):
                root,env=self.fixture(FAILURE_MODE='before-start-signal',ORIGINAL_POLICY=name,ORIGINAL_RETRIES=retries,
                    PREVIOUS_DECLARED_RESTART='no' if name=='no' else 'unless-stopped')
                first,_,starts=self.deploy(root,env);self.assertNotEqual(first.returncode,0);self.assertEqual(starts,[])
                self.assertEqual((root/'policy').read_text(),'no')
                (root/'app/.mission-schema-state.json').rename(root/'approved-schema-evidence.json')
                (root/'calls.jsonl').unlink();env['FAILURE_MODE']='before-migration'
                second,_,starts=self.deploy(root,env);self.assertNotEqual(second.returncode,0);self.assertEqual(len(starts),1)
                self.assertEqual((root/'running').read_text(),'true')
                self.assertEqual((root/'policy').read_text(),name)
                self.assertEqual((root/'retries').read_text(),retries)

    # 영속 기록 부재나 대상 불일치에서는 임시 no의 원래 의도를 추측해 정지·정책 변경하지 않는다.
    def test_ambiguous_restart_intent_blocks_before_quiescence(self):
        root,env=self.fixture(ORIGINAL_POLICY='no',PREVIOUS_DECLARED_RESTART='unless-stopped')
        result,calls,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
        self.assertFalse(any(c=='docker' and a and a[0] in ('update','stop') for c,a in calls))
        root,env=self.fixture(FAILURE_MODE='before-start-signal',ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7')
        first,_,_=self.deploy(root,env);self.assertNotEqual(first.returncode,0)
        (root/'app/.mission-schema-state.json').rename(root/'approved-schema-evidence.json')
        journal=root/'app/.mission-restart-policy.json';saved=json.loads(journal.read_text())
        saved['databaseFingerprint']='f'*64;journal.write_text(json.dumps(saved))
        (root/'calls.jsonl').unlink();env['FAILURE_MODE']='before-migration'
        second,calls,starts=self.deploy(root,env)
        self.assertNotEqual(second.returncode,0);self.assertEqual(starts,[])
        self.assertFalse(any(c=='docker' and a and a[0] in ('update','stop') for c,a in calls))
        self.assertEqual((root/'policy').read_text(),'no')

    # 미래 판별의 프로토콜 모의이며 SQL 성공 검증이 아니다. 대상 기능 누락·불일치·중복은 정지 전에 막는다.
    def test_timeline_target_requires_own_exact_capability_before_stop(self):
        for capability,duplicate in [('',False),('other',False),('mission-text-timeline-v1',True)]:
            with self.subTest(capability=capability,duplicate=duplicate):
                root,env=self.fixture(DB_STATE='complete',ACCOUNT_V14='1',TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',
                    TIMELINE_POSSIBLE='1',TARGET_TIMELINE_CAPABILITY=capability,
                    DUPLICATE_TARGET_CAPABILITY='1' if duplicate else '0')
                result,calls,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
                self.assertFalse(any(c=='docker' and a and a[0] in ('update','stop') for c,a in calls))

    # 대상 응답을 복귀 이미지의 기능으로 대용하지 않고 복귀 이미지 자신의 리소스·완료·버전을 모두 요구한다.
    def test_timeline_rollback_requires_independent_image_proof(self):
        cases=[('',True,False),('other',True,False),('mission-text-timeline-v1',False,False),
               ('mission-text-timeline-v1',True,True),('mission-text-timeline-v1',True,False)]
        for capability,resource,duplicate in cases:
            with self.subTest(capability=capability,resource=resource,duplicate=duplicate):
                root,env=self.fixture(DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',ACCOUNT_V14='1',
                    PREVIOUS_CAPABILITY=CAPABILITY,TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1',
                    TIMELINE_POSSIBLE='1',AFTER_BOOT_TIMELINE_APPLIED='1',TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1',
                    PREVIOUS_TIMELINE_CAPABILITY=capability,PREVIOUS_TIMELINE_RESOURCE='1' if resource else '0',
                    DUPLICATE_PREVIOUS_CAPABILITY='1' if duplicate else '0')
                result,calls,starts=self.deploy(root,env);self.assertNotEqual(result.returncode,0)
                allowed=capability=='mission-text-timeline-v1' and resource and not duplicate
                self.assertEqual(len(starts),2 if allowed else 1)
                self.assertEqual((root/'running').read_text(),'true' if allowed else 'false')
                if allowed:
                    probes=[a for c,a in calls if c=='docker' and a and a[0]=='compose' and 'run' in a]
                    self.assertTrue(any(a[a.index('--project-directory')+1]==str(root/'app') for a in probes))

    # 적용 가능 표식 후 미완료는 정지시키고 표식·쓰기 전 사진 복사 실패만 기존 호환 앱으로 복귀한다.
    def test_pending_timeline_failure_keeps_apps_stopped(self):
        root,env=self.fixture(DB_STATE='complete',AFTER_BOOT_DB_STATE='complete',ACCOUNT_V14='1',
            PREVIOUS_CAPABILITY=CAPABILITY,TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1',
            TIMELINE_POSSIBLE='1',TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1',
            PREVIOUS_TIMELINE_RESOURCE='1',PREVIOUS_TIMELINE_CAPABILITY='mission-text-timeline-v1',
            ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7')
        result,_,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),1)
        self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
        self.assertTrue(json.loads((root/'app/.mission-schema-state.json').read_text())['timelineBoundary'])
        images=json.loads((root/'container-images.json').read_text())
        self.assertEqual(images[(root/'current-id').read_text()],'sha256:'+hashlib.sha256(IMAGE.encode()).hexdigest())
        # 표식 전·쓰기 전임이 확인된 기존 복귀의 기대는 줄이지 않는다.
        root,env=self.fixture(DB_STATE='complete',FAILURE_MODE='before-migration',ACCOUNT_V14='1',
            PREVIOUS_CAPABILITY=CAPABILITY,TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1',
            TIMELINE_POSSIBLE='1',TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1',
            ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7',PREVIOUS_DECLARED_RESTART='on-failure:7')
        result,_,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),1)
        self.assertEqual((root/'running').read_text(),'true')
        self.assertEqual((root/'policy').read_text(),'on-failure');self.assertEqual((root/'retries').read_text(),'7')
        self.assertFalse((root/'app/.mission-schema-state.json').exists())
        images=json.loads((root/'container-images.json').read_text())
        self.assertEqual(images[(root/'current-id').read_text()],'sha256:'+hashlib.sha256(env['PREVIOUS_IMAGE'].encode()).hexdigest())

    # 미션 정책 이전 DB의 무표식·쓰기 전 실패도 V15 대기 가능성만으로 원래 안전한 복귀를 차단하지 않는다.
    def test_pre_policy_pending_timeline_copy_failure_keeps_safe_rollback(self):
        root,env=self.fixture(DB_STATE='pre-v13',FAILURE_MODE='before-migration',TIMELINE_POSSIBLE='1',
            ACCOUNT_POSSIBLE='1',TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',
            TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1',ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7',
            PREVIOUS_DECLARED_RESTART='on-failure:7')
        result,_,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(len(starts),1)
        self.assertEqual((root/'running').read_text(),'true')
        self.assertEqual((root/'policy').read_text(),'on-failure');self.assertEqual((root/'retries').read_text(),'7')
        self.assertFalse((root/'app/.mission-schema-state.json').exists())
        images=json.loads((root/'container-images.json').read_text())
        self.assertEqual(images[(root/'current-id').read_text()],'sha256:'+hashlib.sha256(env['PREVIOUS_IMAGE'].encode()).hexdigest())

    # 사진 복사 실패 뒤 잔여 객체·DB 변경·호환 불명으로 판단되면 표식 전이어도 이전 앱을 기동하지 않는다.
    def test_pre_marker_timeline_rollback_rejects_residue_or_unknown_origin(self):
        cases=[{'AFTER_COPY_TIMELINE_RESIDUE':'1'}, {'AFTER_STOP_TARGET_CHANGED':'1'},
               {'PREVIOUS_CAPABILITY':''}, {'PREVIOUS_ACCOUNT_CAPABILITY':''}]
        for change in cases:
            with self.subTest(change=change):
                options=dict(DB_STATE='complete',FAILURE_MODE='before-migration',ACCOUNT_V14='1',
                    PREVIOUS_CAPABILITY=CAPABILITY,TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',
                    PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1',TIMELINE_POSSIBLE='1',
                    TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1')
                options.update(change);root,env=self.fixture(**options)
                result,_,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
                self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')
                self.assertEqual((root/'current-id').read_text(),'app-container')

    def install_previous_v14_marker(self,root,env,**changes):
        url='jdbc:mysql://db.invalid/example';fingerprint=hashlib.sha256('\0'.join([url,'fixture',url,'fixture']).encode()).hexdigest()
        marker={'format':2,'epoch':CAPABILITY,'phase':'attempted','state':'complete','databaseFingerprint':'c'*64,
            'configurationFingerprint':fingerprint,'accountBoundary':True,'timelineBoundary':False,
            'image':env['PREVIOUS_IMAGE'],'deploymentId':'previous-deployment'}
        marker.update(changes)
        path=root/'app/.mission-schema-state.json';path.write_text(json.dumps(marker));path.chmod(0o600)
        return path

    # 이전 유효 표식은 성공 증거가 아니며 이번 실제 V14 정지 전후 검사와 기존 앱 호환을 만족할 때만 복귀한다.
    def test_previous_non_timeline_marker_keeps_v14_prewrite_rollback(self):
        root,env=self.fixture(DB_STATE='complete',ACCOUNT_V14='1',FAILURE_MODE='before-migration',
            PREVIOUS_CAPABILITY=CAPABILITY,TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1',
            TIMELINE_POSSIBLE='1',TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1',
            ORIGINAL_POLICY='on-failure',ORIGINAL_RETRIES='7',PREVIOUS_DECLARED_RESTART='on-failure:7')
        marker=self.install_previous_v14_marker(root,env);before=marker.read_bytes()
        result,calls,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertTrue((root/'copy-failed').exists());self.assertEqual(len(starts),1)
        self.assertTrue(any(c=='python3' and 'allow-rollback' in a for c,a in calls))
        observations=[json.loads(line) for line in (root/'probe-observations.jsonl').read_text().splitlines()]
        self.assertTrue(observations);self.assertTrue(all(p['proof']['state']=='complete' and p['proof']['accountV14'] is True for p in observations))
        self.assertEqual((root/'running').read_text(),'true');self.assertEqual((root/'policy').read_text(),'on-failure')
        self.assertEqual((root/'retries').read_text(),'7');self.assertEqual(marker.read_bytes(),before)
        current=(root/'current-id').read_text()
        self.assertEqual(json.loads((root/'container-images.json').read_text())[current],'sha256:'+hashlib.sha256(env['PREVIOUS_IMAGE'].encode()).hexdigest())

    # 필드가 빠지거나 현재 실행으로 바뀐 표식은 사진 복사 실패 경로까지 도달해도 복귀를 허용하지 않는다.
    def test_incomplete_or_current_marker_rejects_after_actual_copy_failure(self):
        for field in ['timelineBoundary','deploymentId','image','blank-execution','current-execution']:
            with self.subTest(field=field):
                root,env=self.fixture(DB_STATE='complete',ACCOUNT_V14='1',FAILURE_MODE='before-migration',
                    PREVIOUS_CAPABILITY=CAPABILITY,TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1',
                    TIMELINE_POSSIBLE='1',TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1')
                marker=self.install_previous_v14_marker(root,env)
                if field=='current-execution':env['MARKER_CURRENT_EXECUTION']='1'
                elif field=='blank-execution':
                    record=json.loads(marker.read_text());record['deploymentId']='  ';marker.write_text(json.dumps(record))
                else:
                    record=json.loads(marker.read_text());record.pop(field);marker.write_text(json.dumps(record))
                result,calls,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
                self.assertTrue((root/'copy-failed').exists())
                self.assertTrue(any(c=='python3' and 'allow-rollback' in a for c,a in calls))
                self.assertEqual((root/'running').read_text(),'false');self.assertEqual((root/'policy').read_text(),'no')

    # 참·불리언 아닌 값·손상·다른 DB는 정지 전 판별에서 거절되며 이를 복귀 경로의 대조로 집계하지 않는다.
    def test_invalid_prior_marker_preserves_running_app_before_quiescence(self):
        for value in [True,0,None,'false','corrupt','different-database']:
            with self.subTest(value=value):
                root,env=self.fixture(DB_STATE='complete',ACCOUNT_V14='1',FAILURE_MODE='before-migration',
                    PREVIOUS_CAPABILITY=CAPABILITY,TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1',
                    TIMELINE_POSSIBLE='1',TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1')
                marker=self.install_previous_v14_marker(root,env)
                if value=='corrupt':marker.write_text('{broken')
                else:
                    record=json.loads(marker.read_text())
                    if value=='different-database':record['databaseFingerprint']='d'*64
                    else:record['timelineBoundary']=value
                    marker.write_text(json.dumps(record))
                before=marker.read_bytes();images=(root/'container-images.json').read_bytes();policy=(root/'policy').read_bytes()
                result,calls,starts=self.deploy(root,env)
                self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[]);self.assertEqual(marker.read_bytes(),before)
                self.assertFalse((root/'starts').exists());self.assertEqual((root/'container-images.json').read_bytes(),images)
                self.assertEqual((root/'policy').read_bytes(),policy)
                self.assertFalse((root/'copy-failed').exists());self.assertEqual((root/'running').read_text(),'true')
                self.assert_no_app_mutations(calls)

    # 깨진 표식 링크를 파일 부재로 오인해 덮어쓰거나 기존 정상 앱을 정지하지 않는다.
    def test_broken_marker_link_is_preserved_before_app_mutation(self):
        root,env=self.fixture(DB_STATE='complete',FAILURE_MODE='success',ACCOUNT_V14='1',
            TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',TIMELINE_POSSIBLE='1',TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1')
        marker=root/'app/.mission-schema-state.json';marker.symlink_to(root/'missing-marker')
        target=os.readlink(marker);result,calls,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[])
        self.assertTrue(marker.is_symlink());self.assertEqual(os.readlink(marker),target)
        self.assertEqual((root/'running').read_text(),'true')
        self.assert_no_app_mutations(calls)

    # 이전 실행의 V15 표식은 현재 실행의 쓰기 전 증거로 치환하거나 삭제하지 않는다.
    def test_old_timeline_marker_blocks_pre_marker_rollback(self):
        root,env=self.fixture(DB_STATE='complete',FAILURE_MODE='before-migration',ACCOUNT_V14='1',
            PREVIOUS_CAPABILITY=CAPABILITY,TARGET_ACCOUNT_CAPABILITY='withdrawal-v1',PREVIOUS_ACCOUNT_CAPABILITY='withdrawal-v1',
            TIMELINE_POSSIBLE='1',TARGET_TIMELINE_CAPABILITY='mission-text-timeline-v1')
        url='jdbc:mysql://db.invalid/example';fingerprint=hashlib.sha256('\0'.join([url,'fixture',url,'fixture']).encode()).hexdigest()
        marker={'format':2,'epoch':CAPABILITY,'phase':'attempted','databaseFingerprint':'c'*64,
            'configurationFingerprint':fingerprint,'accountBoundary':True,'timelineBoundary':True,'deploymentId':'previous-deployment'}
        state=root/'app/.mission-schema-state.json';state.write_text(json.dumps(marker));state.chmod(0o600)
        before=state.read_bytes();result,calls,starts=self.deploy(root,env)
        self.assertNotEqual(result.returncode,0);self.assertEqual(starts,[]);self.assertEqual(state.read_bytes(),before)
        self.assertFalse(any(c=='docker' and a and a[0] in ('stop','update','start') for c,a in calls))


class DeploymentCreationTimestampTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        import importlib.util
        spec=importlib.util.spec_from_file_location('schema_guard_fixture',ROOT/'deployment-schema-guard.py')
        cls.guard=importlib.util.module_from_spec(spec);spec.loader.exec_module(cls.guard)

    # UTC와 소수부 0~9자리를 나노초 정수로 보존하며 3·6·9자리도 같은 규칙을 따른다.
    def test_exact_utc_fraction_lengths(self):
        base=self.guard.created_nanos('2026-12-29T06:52:49Z')
        for fraction in ['', '1','12','123','1234','12345','123456','1234567','12345678','123456789']:
            for suffix in ['Z','+00:00']:
                value='2026-12-29T06:52:49'+('.'+fraction if fraction else '')+suffix
                self.assertEqual(self.guard.created_nanos(value),base+int(fraction.ljust(9,'0') or '0'))

    # 잘못된 달력·미확인 시간대·10자리 소수는 허용 범위를 넓혀 해석하지 않는다.
    def test_invalid_creation_timestamps(self):
        for value in ['2026-13-29T06:52:49Z','2026-12-29T25:52:49Z','2026-02-30T06:52:49Z',
                      '2026-12-29T06:52:60Z','2026-12-29T06:52:49.1234567890Z',
                      '2026-12-29T06:52:49','2026-12-29T06:52:49+09:00','2026-12-29T06:52:49-00:00',
                      '2026-12-29T06:52:49.Z','2026-12-29T06:52:49.１２３Z','2026-12-29T06:52:49Z ']:
            with self.assertRaises(ValueError):self.guard.created_nanos(value)

    # 경계의 1나노초 전후를 반올림하거나 허용 오차로 흡수하지 않는다.
    def test_nanosecond_boundaries_are_not_widened(self):
        edge=self.guard.created_nanos('2026-12-29T06:52:49.123456789Z')
        self.assertTrue(self.guard.creation_in_range(edge,edge,edge))
        self.assertFalse(self.guard.creation_in_range(edge-1,edge,edge+1))
        self.assertFalse(self.guard.creation_in_range(edge+1,edge-1,edge))
        self.assertFalse(self.guard.creation_in_range(float(edge),edge,edge))


if __name__=='__main__':
    unittest.main()
