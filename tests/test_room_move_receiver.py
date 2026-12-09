import importlib.util,json,pathlib,tempfile,unittest
from io import BytesIO
SPEC=importlib.util.spec_from_file_location('room_sync_test',pathlib.Path(__file__).resolve().parents[1]/'server'/'room_sync_diagnostics.py')
mod=importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(mod)

class Handler:
    def __init__(self,key,obj):
        raw=json.dumps(obj).encode()
        self.headers={'X-Room-Sync-Key':key,'Content-Length':str(len(raw))}
        self.rfile=BytesIO(raw)
        self.close_connection=False
        self.result=None
    def json(self,response,status):
        self.result=status

class ReceiverTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        base=pathlib.Path(self.temp.name)
        mod.TOKEN=base/'key'
        mod.TOKEN.write_text('fixture-only')
        mod.DEST=base/'recent.json'
        mod.FAILURES=base/'errors.json'
        mod.SYNC_RUNS=base/'sync-runs.json'
        self.report={
          'schemaVersion':1,'appVersion':'test',
          'operation':'roomSyncRun','timestamp':'2026-11-18T20:30:00Z',
          'errorCode':0,'errorMessage':'','subErrors':[],
          'result':{'trigger':'MANUAL','outcome':'SUCCESS'}}
    def tearDown(self):
        self.temp.cleanup()
    def send(self,report,key='fixture-only'):
        h=Handler(key,report)
        mod.receive(h)
        return h.result
    def test_obsolete_move_test_reports_rejected(self):
        report=dict(self.report,operation='roomMoveTest',
          result={'mode':'AUTO_SYNC','deviceName':'Lamp','fromRoom':'Stue','toRoom':'Kontor',
                  'outcome':'AUTO_SYNC_VERIFIED','details':'','verified':True,'attempted':True})
        self.assertEqual(400,self.send(report))
        self.assertFalse(mod.DEST.exists())
    def test_store_and_retain_private_records(self):
        for _ in range(1003):
            self.assertEqual(200,self.send(self.report))
        self.assertEqual(len(json.loads(mod.SYNC_RUNS.read_text())),1000)
        self.assertEqual(len(json.loads(mod.DEST.read_text())),20)
        self.assertEqual(mod.SYNC_RUNS.stat().st_mode & 0o777,0o600)
    def test_unauthorized_denied(self):
        self.assertEqual(403,self.send(self.report,key='incorrect'))
        self.assertFalse(mod.SYNC_RUNS.exists())
    def test_unknown_result_field_denied(self):
        report=dict(self.report,result=dict(self.report['result'],unexpected='not allowed'))
        self.assertEqual(400,self.send(report))
        self.assertFalse(mod.SYNC_RUNS.exists())
    def test_sync_run_reports_distinguish_manual_background_and_outcome(self):
        for trigger in ('MANUAL','BACKGROUND'):
            for outcome in ('SUCCESS','PARTIAL','FAILED','SKIPPED'):
                report=dict(self.report,errorCode=int(outcome in {'PARTIAL','FAILED'}),
                    result={'trigger':trigger,'outcome':outcome})
                self.assertEqual(200,self.send(report))
        self.assertEqual(len(json.loads(mod.SYNC_RUNS.read_text())),8)
    def test_sync_run_rejects_false_success_and_private_fields(self):
        for result,code in [({'trigger':'BACKGROUND','outcome':'FAILED'},0),
            ({'trigger':'BACKGROUND','outcome':'SUCCESS','deviceName':'private'},0),
            ({'trigger':'FAKE','outcome':'SUCCESS'},0)]:
            self.assertEqual(400,self.send(dict(self.report,errorCode=code,result=result)))
        self.assertFalse(mod.SYNC_RUNS.exists())
if __name__=='__main__':unittest.main()
