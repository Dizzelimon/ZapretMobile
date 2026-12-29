"""Loopback only. Run python3 test-video.py /path/to/ciadpi, not as root."""
from contextlib import contextmanager, closing, ExitStack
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
    assert len(order) == 6 and set(order) == set(methods) and order[0] == "video_disorder"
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
                    assert time.monotonic()-t>.05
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

    def silent(client, count, stack):
        client.settimeout(3)
        client.sendall(host)
        for _ in range(count):
            receive(stack.enter_context(accepted(srv)))
        try: assert client.recv(1)==b''
        except ConnectionResetError: pass

    def choices():
        return re.findall(r'video: (?:start|retry) .*?method=(\d+) server=(\d+)',transcript[0])

    # The first client exhausts its three tries. The next one must not repeat
    # those failures. A successful sixth method survives two small responses.
    with proxy(*flags(core)) as port, ExitStack() as stack:
        with closing(request(port,dst)[0]) as client:
            silent(client, 3, stack)
        with closing(request(port,dst)[0]) as client:
            client.sendall(host)
            for _ in range(3):
                server=stack.enter_context(accepted(srv))
                receive(server)
            server.sendall(b'x'*131072)
            assert exactly(client,131072)==b'x'*131072
        transfer(first,539)
        transfer(first,6074)
        transfer(b'rr12---sn-fixture.googlevideo.com',131072)
        transfer(other,131072)
        transfer(first,131072)
    assert choices()==[(str(i),'1') for i in range(1,7)]+[('6','1'),('6','1'),('6','2'),('1','3'),('6','1')], choices()
    print('PASS next video skips three failed choices, keeps working method despite two short closes, seeds exact siblings only')

    with proxy(*flags(core)) as port, ExitStack() as stack:
        for count in (3,3,1):
            with closing(request(port,dst)[0]) as client:
                silent(client, count, stack)
        # The old 15-second cooldown has elapsed, but the endpoint is still silent.
        time.sleep(16)
        with closing(request(port,dst)[0]) as client:
            silent(client, 1, stack)
        transfer(first,131072)
        with closing(request(port,dst)[0]) as client:
            silent(client, 3, stack)
    assert [m for m,_ in choices()][:6]==list('123456') and len(choices())==12,choices()
    assert transcript[0].count('video: zero')==11
    assert transcript[0].count('video: backoff')==1
    print('PASS recovery lasts beyond the old cooldown, normal retries resume on reply')

    # Three application requests in parallel, not three proxy probes. The
    # second gets data, the first is cancelled and the third times out later.
    with proxy(*flags(core)) as port, ExitStack() as stack:
        pairs=[]
        for _ in range(3):
            c=stack.enter_context(closing(request(port,dst)[0]))
            c.sendall(host)
            a=stack.enter_context(accepted(srv))
            receive(a)
            pairs.append((c,a))
        pairs[1][1].sendall(b'x'*131072)
        assert exactly(pairs[1][0],131072)==b'x'*131072
        pairs[0][0].close()
        with accepted(srv) as retry:
            receive(retry)
            retry.sendall(b'yes')
            assert exactly(pairs[2][0],3)==b'yes'
        transfer(first,131072)
    assert [m for m,_ in choices()]==list('12322'),choices()
    assert transcript[0].count('video: cancel')==1,transcript[0]
    assert transcript[0].count('video: zero')==1
    print('PASS three concurrent clients try distinct methods, cancellation is neutral, retry reuses proven method')

    # A timeout from an older socket cannot invalidate more recent evidence
    # for the same method.
    with proxy(*flags(core)) as port, ExitStack() as stack:
        transfer(first,131072)
        client=stack.enter_context(closing(request(port,dst)[0]))
        client.sendall(host)
        receive(stack.enter_context(accepted(srv)))
        transfer(first,131072)
        with accepted(srv) as retry:
            receive(retry)
            retry.sendall(b'ok')
            assert exactly(client,2)==b'ok'
        transfer(first,131072)
    assert [m for m,_ in choices()]==list('11121'),choices()
    assert 'video: rotate' not in transcript[0]
    print('PASS stale failure cannot demote a fresh success on the same method')

    with proxy(*flags(core)) as port, ExitStack() as stack:
        # Keep a client alive and recycle its hint with 32 other hostnames.
        old=stack.enter_context(closing(request(port,dst)[0]))
        old.sendall(host)
        old_server=stack.enter_context(accepted(srv))
        receive(old_server)
        old_server.sendall(b'hello')
        assert exactly(old,5)==b'hello'
        for i in range(32):
            transfer(('rr1---sn-slot%d.googlevideo.com'%i).encode(),203)
        old.close()
        time.sleep(.05)
    assert 'video: rotate' not in transcript[0]
    print('PASS closing an evicted server cannot change another server preference')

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
