import json,re,pathlib,os
base=pathlib.Path(os.environ.get('OUT','evidence/stream-relay'))
traces=sorted(base.glob('turn-syscalls.*'))
opens=[];syncs=[]
for p in traces:
 for line in p.read_text().splitlines():
  if re.search(r'\b(?:open|openat|creat)\(',line) and re.search(r'O_(?:WRONLY|RDWR|CREAT)|\bcreat\(',line): opens.append({'trace':p.name,'line':line})
  if re.search(r'\b(?:pwrite64|fsync|fdatasync|msync)\(',line):syncs.append({'trace':p.name,'line':line})
allowed=['/dev/null','/dev/shm/ql-stream-turn.pid']
unexpected=[v for v in opens if not any('"'+a+'"' in v['line'] for a in allowed)]
r={'scope':'only this local coturn process and traced descendants during one isolated transfer; not public provider or OS swap audit','traceFiles':len(traces),'writableOpens':opens,'unexpectedWritableOpens':unexpected,'pwriteOrSyncCalls':syncs,'assessment':'No file-content persistence observed in coturn: only /dev/null and tmpfs PID opened for writing.' if not unexpected and not syncs else 'Review required'}
(base/'turn-storage-assessment.json').write_text(json.dumps(r,indent=2))
print(json.dumps(r,indent=2))
assert traces and not unexpected and not syncs
