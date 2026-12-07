#!/usr/bin/env python3
"""부팅용 systemd 유닛이 배포 묶음에 포함되고, 배포 중 앱을 다시 시작하지 않는지 검사한다."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
UNIT = ROOT / 'deploy' / 'ooga-app.service'
DEPLOY = (ROOT / 'deploy.sh').read_text()
WORKFLOW = (ROOT / '.github' / 'workflows' / 'deploy.yml').read_text()
DOCS = (ROOT / 'docs' / 'deployment.md').read_text()


class OogaAppUnitTest(unittest.TestCase):
    def test_unit_file_starts_compose_on_boot(self):
        text = UNIT.read_text()
        self.assertIn('Requires=docker.service', text)
        self.assertIn('After=docker.service network-online.target', text)
        self.assertIn('Type=oneshot', text)
        self.assertIn('RemainAfterExit=yes', text)
        self.assertIn('Environment=COMPOSE_PROJECT_NAME=app', text)
        self.assertIn('EnvironmentFile=-/opt/ooga/app/.compose-project', text)
        self.assertIn(
            'ExecStart=/usr/bin/docker compose -p ${COMPOSE_PROJECT_NAME} --project-directory /opt/ooga/app up -d --no-deps app',
            text,
        )
        self.assertIn(
            'ExecStop=/usr/bin/docker compose -p ${COMPOSE_PROJECT_NAME} --project-directory /opt/ooga/app stop app',
            text,
        )
        self.assertNotIn(' -p app ', text)
        self.assertIn('WantedBy=multi-user.target', text)

    def test_workflow_packs_unit_file(self):
        self.assertIn('deploy/ooga-app.service', WORKFLOW)
        self.assertIn('python3 scripts/test_ooga_app_unit.py', WORKFLOW)

    def test_deploy_enables_unit_without_starting(self):
        self.assertIn('install_boot_unit', DEPLOY)
        self.assertIn('systemctl enable ooga-app.service', DEPLOY)
        self.assertIn('systemctl daemon-reload', DEPLOY)
        self.assertNotIn('systemctl enable --now', DEPLOY)
        self.assertNotIn('systemctl start ooga-app.service', DEPLOY)
        self.assertNotIn('systemctl restart ooga-app.service', DEPLOY)
        # 기동 확인이 끝난 뒤에만 유닛을 설치해, 실패 시 앱을 불필요하게 롤백하지 않는다.
        success = DEPLOY.rfind('ACTIVATED=0')
        install = DEPLOY.rfind('install_boot_unit')
        self.assertGreater(success, 0)
        self.assertGreater(install, success)

    def test_deploy_persists_compose_project_after_success(self):
        self.assertIn('persist_compose_project', DEPLOY)
        self.assertIn("printf 'COMPOSE_PROJECT_NAME=%s\\n' \"$APP_PROJECT\"", DEPLOY)
        self.assertIn('"$DEST/.compose-project"', DEPLOY)
        success = DEPLOY.rfind('ACTIVATED=0')
        persist = DEPLOY.rfind('persist_compose_project')
        install = DEPLOY.rfind('install_boot_unit')
        self.assertGreater(persist, success)
        self.assertGreater(install, persist)

    def test_deploy_installs_unit_idempotently(self):
        self.assertIn('cmp -s', DEPLOY)
        self.assertIn('/etc/systemd/system/ooga-app.service', DEPLOY)
        self.assertIn('$SOURCE/deploy/ooga-app.service', DEPLOY)

    def test_docs_mention_boot_unit(self):
        self.assertIn('/etc/systemd/system/ooga-app.service', DOCS)
        self.assertIn('deploy/ooga-app.service', DOCS)
        self.assertIn('/opt/ooga/app/.compose-project', DOCS)
        self.assertIn('systemctl is-enabled ooga-app.service', DOCS)

    def test_missing_unit_fails_closed(self):
        # 함수가 원본 파일을 요구하는지 구문으로만 확인한다. 실제 systemctl은 호출하지 않는다.
        self.assertIn('systemd 유닛 파일이 없습니다', DEPLOY)
        self.assertTrue(UNIT.is_file())
        self.assertGreater(UNIT.stat().st_size, 0)


if __name__ == '__main__':
    unittest.main()
