"""Serves a small test playlist with a guide and three streams over plain HTTP, like many IPTV providers do."""
import http.server, pathlib, subprocess, sys, tempfile, time

PORT = 8099
log = open(sys.argv[1], "w", buffering=1)
root = pathlib.Path(tempfile.mkdtemp())
X264 = ["-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-g", "50", "-b:v", "1M", "-c:a", "aac"]
SOUND = ["-f", "lavfi", "-i", "sine=440"]
subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "smptebars=s=1280x720:r=25", *SOUND, "-t", "120", *X264, "-f", "mpegts", root / "two"], check=True)
subprocess.Popen(["ffmpeg", "-v", "error", "-re", "-f", "lavfi", "-i", "testsrc2=s=1280x720:r=25", *SOUND, *X264, "-f", "hls", "-hls_time", "2",
                  "-hls_list_size", "6", "-hls_flags", "delete_segments", root / "one.m3u8"])

def stamp(minutes): return time.strftime("%Y%m%d%H%M%S +0000", time.gmtime(time.time() + minutes * 60))

(root / "guide.xml").write_text(f"""<?xml version="1.0"?><!DOCTYPE tv SYSTEM "xmltv.dtd"><tv>
<channel id="one"><display-name>Test One</display-name></channel>
<programme channel="one" start="{stamp(-30)}" stop="{stamp(60)}"><title>Morning test card</title></programme>
<programme channel="one" start="{stamp(60)}" stop="{stamp(120)}"><title>Evening test card</title></programme></tv>""")
base = f"http://10.0.2.2:{PORT}"
(root / "list.m3u").write_text(f"""#EXTM3U url-tvg="{base}/guide.xml"
#EXTINF:-1 tvg-id="one" group-title="News",Test One
{base}/one.m3u8
#EXTINF:-1 group-title="Sport",Test Two
{base}/moved
#EXTINF:-1 group-title="Sport",Test Three
{base}/missing
""")

class Handler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *args): super().__init__(*args, directory=str(root))
    def log_message(self, text, *args): log.write(time.strftime("%T ") + text % args + "\n")
    def do_GET(self):
        if self.path == "/moved":
            self.send_response(302); self.send_header("Location", "/two"); self.end_headers()
        else:
            super().do_GET()

print("ready", flush=True)
http.server.ThreadingHTTPServer(("", PORT), Handler).serve_forever()
