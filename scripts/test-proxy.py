"""Loopback HTTP -> JVM -> native SOCKS5 -> TLS / plaintext, with a temporary CA."""
import pathlib, socket, subprocess, ssl, threading, tempfile, sys, time
from concurrent.futures import ThreadPoolExecutor

def head(sock):
    data = b''
    while not data.endswith(b'\r\n\r\n'):
        b = sock.recv(1)
        assert b and len(data) < 32768
        data += b
    return data

def local(port):
    return socket.create_connection(('127.0.0.1', port), 5)

with tempfile.TemporaryDirectory() as d, socket.create_server(('127.0.0.1', 0), backlog=48) as srv:
    dest = srv.getsockname()[1]
    srv.settimeout(8)
    cert, key = d+'/srv.pem', d+'/key.pem'
    subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-keyout',key,'-out',cert,'-days','1','-nodes','-subj','/CN=fixture','-addext','subjectAltName=DNS:*.googlevideo.com'],check=True,stderr=subprocess.DEVNULL)
    tc = ssl.create_default_context(cafile=cert)
    ts = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ts.load_cert_chain(cert,key)
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        backend = sock.getsockname()[1]
    native = subprocess.Popen([sys.argv[1],'-i','127.0.0.1','-p',str(backend),'-X','-U','-Kt','-V'+str(dest),'-H:googlevideo.com','-k','-G1600','-d1','-s-8+se'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    java = subprocess.Popen(['java','-cp',sys.argv[2],'com.zapretmobile.app.vpn.ProxyFixtureKt',str(backend)],stdout=subprocess.PIPE,stdin=subprocess.PIPE)
    try:
        port = int(java.stdout.readline())
        assert native.poll() is None
        def serve():
            conn,_ = srv.accept()
            with conn:
                conn.settimeout(8)
                with ts.wrap_socket(conn,server_side=True) as ss:
                    n = ss.recv(1)
                    assert n
                    ss.sendall(n*262144)
                    assert ss.recv(1) == b'K'
        def read(n):
            with local(port) as sock:
                sock.sendall(b'CONN')
                time.sleep(.005)
                sock.sendall(f'ECT localhost:{dest} HTTP/1.1\r\nHost: localhost:{dest}\r\n\r\n'.encode())
                assert b' 200 ' in head(sock)
                with tc.wrap_socket(sock,server_hostname='rr%d---sn-loop.googlevideo.com'%(n%4+1)) as tls:
                    tls.sendall(bytes([n]))
                    buf = bytearray()
                    while len(buf)<262144:
                        data = tls.recv(32768)
                        assert data
                        buf.extend(data)
                    assert buf == bytes([n])*262144
                    tls.sendall(b'K')
        with ThreadPoolExecutor(12) as a, ThreadPoolExecutor(12) as b:
            for i in range(0,60,12):
                tasks = [a.submit(serve) for _ in range(12)] + [b.submit(read,n) for n in range(i,i+12)]
                for t in tasks: t.result(timeout=12)
        print('PASS 60 concurrent-batch CONNECT sessions with verified TLS, four names and 15 MiB')
        with local(port) as client:
            client.sendall(f'POST http://127.0.0.1:{dest}/foo?bar=4 HTTP/1.1\r\nHost: wrong\r\nProxy-Authorization: secret\r\nContent-Length: 4\r\n\r\nbody'.encode())
            with srv.accept()[0] as raw:
                raw.settimeout(4)
                h = head(raw)
                assert h.startswith(f'POST /foo?bar=4 HTTP/1.1\r\nHost: 127.0.0.1:{dest}\r\n'.encode()), h
                assert b'secret' not in h and b'wrong' not in h
                assert raw.recv(4, socket.MSG_WAITALL) == b'body'
                raw.sendall(b'HTTP/1.1 204 No Content\r\n\r\n')
                assert b' 204 ' in head(client)
        for target in ['user@localhost:443',f'127.0.0.1:{port}', 'localhost:0','bad host','host:80000']:
            with local(port) as client:
                client.sendall(f'CONNECT {target} HTTP/1.1\r\n\r\n'.encode())
                assert b' 400 ' in head(client)
        with local(port) as waiting:
            waiting.sendall(b'CONNECT ')
            time.sleep(.05)
            output,_=java.communicate(b'close\n',timeout=6)
            assert b'rebound' in output and java.returncode==0
            try: assert waiting.recv(1)==b''
            except ConnectionResetError: pass
        print('PASS HTTP POST, stripped proxy credentials, invalid authorities, shutdown and immediate port reuse')
    finally:
        if java.poll() is None: java.kill()
        java.wait(timeout=3)
        native.terminate()
        native.wait(timeout=3)
