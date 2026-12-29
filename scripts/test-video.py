"""Loopback only. Run python3 test-video.py /path/to/ciadpi, not as root."""
from contextlib import contextmanager, closing
from pathlib import Path
import socket, struct, time, subprocess, sys, tempfile, re

exe=str(Path(sys.argv[1]).resolve())
ip='127.0.0.1'
def u16(n): return struct.pack('!H',n)
def exactly(sock,n):
    b=b''
    while len(b)<n:
        p=sock.recv(n-len(b))
        assert p, ('EOF',len(b),n)
        b+=p
    return b
@contextmanager
def proxy(*args):
    with socket.socket() as f:
        f.bind((ip,0))
        port=f.getsockname()[1]
    with tempfile.TemporaryFile() as logs:
        p=subprocess.Popen([exe,'-i',ip,'-p',str(port),'-X','-x','1',*args],stderr=logs,stdout=logs)
        try:
            for _ in range(100):
                if p.poll() is not None: raise RuntimeError('ciadpi failed')
                try:
                    socket.create_connection((ip,port),.15).close()
                    break
                except OSError: time.sleep(.01)
            yield port
        except BaseException:
            logs.seek(0)
            print(logs.read().decode(errors='replace')[-2400:])
            raise
        finally:
            p.terminate()
            p.wait(timeout=2)
            logs.seek(0)
            transcript[:] = [logs.read().decode(errors='replace')]
def request(port,dest,cmd=1):
    sock=socket.create_connection((ip,port),2)
    sock.sendall(b'\x05\x01\x00')
    assert exactly(sock,2)==b'\x05\x00'
    sock.sendall(bytes([5,cmd,0,1])+socket.inet_aton(ip if cmd==1 else '0.0.0.0')+u16(dest))
    resp=exactly(sock,10)
    assert resp[:4]==b'\x05\x00\x00\x01',resp
    return sock,(socket.inet_ntoa(resp[4:8]),int.from_bytes(resp[8:],'big'))
def hello(host=b'rr2---sn-fixture.googlevideo.com'):
    # A parser fixture. Padding puts the first host byte at offset 1758.
    start=b'\x03\x03'+bytes(32)+b'\0\0\2\x13\1\1\0'
    name=b'\0'+u16(len(host))+host
    pad=1758-(9+len(start)+2+4+9)
    ext=u16(21)+u16(pad)+bytes(pad)+bytes(2)+u16(2+len(name))+u16(len(name))+name
    body=start+u16(len(ext))+ext
    hs=b'\1'+len(body).to_bytes(3,'big')+body
    record=b'\x16\3\1'+u16(len(hs))+hs
    assert record.index(host)==1758
    return record
def read_record(sock):
    hdr=exactly(sock,5)
    assert hdr[:3]==b'\x16\3\1'
    return exactly(sock,int.from_bytes(hdr[3:],'big'))
def accepted(s):
    f,_=s.accept()
    f.settimeout(1.7)
    return f
transcript=[]
host=hello()
def receive(sock):
    data=b''
    while len(data)<len(host)-5:
        data+=read_record(sock)
    assert data==host[5:]
fixture=(Path(__file__).resolve().parents[1] / 'app/src/main/java/com/zapretmobile/app/data/VideoProfiles.kt').read_text()
macros={}
for name,v in re.findall(r'val (\w+) = "([^"]+)"',fixture):
    macros[name]=v
def flags(s):
    for k,v in macros.items():s=s.replace('$'+k,v)
    return s.replace("-V443","-V"+str(dst)).split()
with socket.create_server((ip,0)) as srv:
    srv.settimeout(2)
    dst=srv.getsockname()[1]
    trials = [('video_plain', '$scope')] + re.findall(r'VideoProfile\("([^"]+)", "[^"]+", "([^"]+)"',fixture)
    methods = dict(trials)
    order = re.findall(r'"(video_\w+)"', re.search(r'defaultOrder = listOf\(([^)]*)',fixture)[1])
    assert len(set(order)) == 3 and order[0] == "video_disorder"
    core = ' -At '.join(methods[m].replace('$scope', '$scope -k -G350') for m in order)
    for x in ('0','251','-1','soup'):
        assert subprocess.run([exe,'-J'+x],stderr=subprocess.DEVNULL,stdout=subprocess.DEVNULL,timeout=2).returncode!=0
    for level in ('0','1'):
        with proxy('-x',level,*flags(core),'-An','-Kt','-s0+s','-s1+s','-s3+s','-r1+s') as port:
            with closing(request(port,dst)[0]) as client, accepted(srv) as a:
                client.sendall(host)
                start=time.monotonic()
                receive(a)
                with accepted(srv) as b:
                    assert 0.28<time.monotonic()-start<1.6
                    t=time.monotonic()
                    receive(b)
                    assert time.monotonic()-t>.055
                    with accepted(srv) as c:
                        receive(c)
                        c.sendall(b'yes')
                        assert exactly(client,3)==b'yes'
            for name in (b'youtubei.googleapis.com',b'googlevideo.com.other.net',b'notgooglevideo.com'):
                plain=hello(name)
                with closing(request(port,dst)[0]) as client, accepted(srv) as server:
                    client.sendall(plain)
                    assert read_record(server)+read_record(server)==plain[5:]
                    time.sleep(.41)
                    server.sendall(b'OK')
                    assert exactly(client,2)==b'OK'
            with closing(request(port,dst)[0]) as client, accepted(srv) as a:
                client.sendall(host)
                receive(a)
                a.sendall(b'yes')
                assert exactly(client,3)==b'yes'
                time.sleep(.5)
                a.sendall(b'OK')
                assert exactly(client,2)==b'OK'
        if level=='1':
            assert 'split cancel' not in transcript[0],transcript[0]
            print(*(s for s in transcript[0].splitlines() if 'timeo' in s or 'host:' in s or 'split wait' in s),sep='\n')
        print('PASS 3 attempts with complete ClientHello, cancellation on reply, feed and lookalikes unaffected, debug='+level)
    assert len(trials) == 6
    for name,args in trials:
        with proxy(*flags(args)) as port:
            with closing(request(port,dst)[0]) as client, accepted(srv) as server:
                client.sendall(host)
                receive(server)
                server.sendall(b'OK')
                assert exactly(client,2)==b'OK'
        assert 'split cancel' not in transcript[0] and 'tlsrec error' not in transcript[0]
        print('PASS',name)

    # Reproduce repeated small server replies, then an independent, large
    # transfer on a fresh socket. Keep the same loopback IP for different SNIs.
    with proxy(*flags(core)) as port:
        def transfer(name, size):
            record=hello(name)
            with closing(request(port,dst)[0]) as client, accepted(srv) as server:
                client.sendall(record)
                data=b''
                while len(data)<len(record)-5:
                    data+=read_record(server)
                assert data == record[5:]
                server.sendall(b'x'*size)
                assert exactly(client,size)==b'x'*size
            time.sleep(.04)
        first=b'rr2---sn-fixture.googlevideo.com'
        other=b'rr2---sn-other.googlevideo.com'
        transfer(first,203)
        transfer(first,5137)
        transfer(other,203)
        transfer(first,131072)
        transfer(first,132000)
    assert 'video: retry' not in transcript[0]
    assert transcript[0].count('video: rotate')==1
    assert re.findall(r'video: (?:partial|bulk) .*method=(\d+)',transcript[0])==['1','1','1','2','2'],transcript[0]
    assert transcript[0].count('video: bulk')==2
    print('PASS short replies change only the next socket, separate SNI, keep large transfer method')

    with proxy(*flags(core)) as port:
        with closing(request(port,dst)[0]) as client, accepted(srv) as server:
            client.sendall(host)
            receive(server)
            client.sendall(b'extra')
            assert exactly(server,5)==b'extra'
            time.sleep(.48)
            server.sendall(b'OK')
            assert exactly(client,2)==b'OK'
        with closing(request(port,dst)[0]) as client, accepted(srv) as server:
            client.sendall(host + b'extra')
            receive(server)
            assert exactly(server,5)==b'extra'
            time.sleep(.48)
            server.sendall(b'OK')
            assert exactly(client,2)==b'OK'
    assert 'video: retry' not in transcript[0]
    print('PASS extra client bytes are never replayed')

    for reset in (False, True):
        with proxy(*flags(core)) as port:
            with closing(request(port,dst)[0]) as client:
                client.sendall(host)
                with accepted(srv) as a:
                    receive(a)
                    if reset:
                        a.setsockopt(socket.SOL_SOCKET,socket.SO_LINGER,struct.pack("ii",1,0))
                with accepted(srv) as b:
                    receive(b)
                    b.sendall(b'ok')
                    assert exactly(client,2)==b'ok'
        assert transcript[0].count('video: retry')==1
        print('PASS zero-byte upstream disconnect, reset=',reset)

    with proxy(*flags(core),'-An','-Kt','-s1') as port:
        with closing(request(port,dst)[0]) as client, accepted(srv) as a:
            client.sendall(host)
            receive(a)
            with accepted(srv) as b:
                receive(b)
                with accepted(srv) as c:
                    receive(c)
                    try: assert client.recv(1)==b''
                    except ConnectionResetError: pass
    assert transcript[0].count('video: retry')==2 and transcript[0].count('video: zero')==3
    assert transcript[0].count('new conn:')==3
    print('PASS silence bounded to three attempts, no spillover into site profile')

# Real TLS on loopback with an ephemeral certificate and per-process trust.
import ssl, threading
with tempfile.TemporaryDirectory() as td, socket.create_server((ip,0)) as srv:
    cert, key = td+'/cert.pem', td+'/key.pem'
    name='rr2---sn-fixture.googlevideo.com'
    subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-keyout',key,'-out',cert,'-days','1','-nodes','-subj','/CN='+name,'-addext','subjectAltName=DNS:'+name],check=True,stderr=subprocess.DEVNULL)
    tc=ssl.create_default_context(cafile=cert)
    ts=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ts.load_cert_chain(cert,key)
    srv.settimeout(8)
    dst=srv.getsockname()[1]
    packet=b'A'*(128*1024)
    for opts in [core] + [args for _,args in trials]:
        profile = flags(opts)
        failfirst=opts==core
        def serve():
            silent=accepted(srv) if failfirst else None
            try:
                with accepted(srv) as raw:
                    raw.settimeout(7)
                    with ts.wrap_socket(raw,server_side=True) as ss:
                        assert exactly(ss,3)==b'GET'
                        ss.sendall(packet)
                        assert exactly(ss,2)==b'OK'
            finally:
                if silent: silent.close()
        with proxy(*profile) as port:
            thread=threading.Thread(target=serve,daemon=True)
            thread.start()
            with closing(request(port,dst)[0]) as client:
                client.settimeout(8)
                with tc.wrap_socket(client,server_hostname=name) as sock:
                    sock.sendall(b'GET')
                    assert exactly(sock,len(packet))==packet
                    sock.sendall(b'OK')
            thread.join(3)
            assert not thread.is_alive()
        if failfirst: assert 'timeout (' in transcript[0]
        print('PASS TLS and 128 KiB',opts,'first attempt silent' if failfirst else '')
