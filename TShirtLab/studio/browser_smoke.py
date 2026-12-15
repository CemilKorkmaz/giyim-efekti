"""Real Chromium + localhost + actual MobileSAM, without mocked endpoints.

Run from TShirtLab. Test data is the repository's existing flat tee sample.
Browser/driver is a CI-only dependency.
"""
import base64
import io
import json
import subprocess
import sys
import time
import urllib.request
import zipfile
from pathlib import Path
import numpy as np
from PIL import Image
from playwright.sync_api import sync_playwright, expect

URL="http://127.0.0.1:8765"
OUT=Path("studio/reports/browser-smoke")

def alpha(payload):
    return np.asarray(Image.open(io.BytesIO(base64.b64decode(payload["images"]["06-cutout"]))))[:,:,3]

def browser_test(page):
    errors=[]
    foreign=[]
    page.on("pageerror",lambda e:errors.append(str(e)))
    page.on("request",lambda r:foreign.append(r.url) if r.url.startswith(("http://","https://")) and not r.url.startswith(URL+"/") else None)
    page.goto(URL+"/")
    expect(page.locator("#availability")).to_contain_text("sam: hazır")
    page.locator("#file").set_input_files("app/src/main/assets/sample/tee_sample.jpg")
    page.locator("#mode").select_option("flat")
    photo=page.locator("#photo")
    expect(photo).to_be_visible()
    page.wait_for_function("document.getElementById('photo').naturalWidth>0")
    rect=photo.bounding_box()
    photo.click(position={"x":rect["width"]*.5,"y":rect["height"]*.5})
    photo.click(position={"x":rect["width"]*.02,"y":rect["height"]*.02},modifiers=["Shift"])
    with page.expect_response(lambda r:r.url==URL+"/api/run" and r.request.method=="POST",timeout=120000) as response:
        page.locator("#go").click()
    res=response.value
    assert res.ok,res.text()[:300]
    original=res.json()
    sections=page.locator("#results > section")
    expect(sections).to_have_count(1)
    first=sections.first
    expect(first.get_by_text("Erkek avatar — deneysel",exact=True)).to_be_visible()
    expect(first.get_by_text("Kadın avatar — deneysel",exact=True)).to_be_visible()
    base_alpha=alpha(original)
    h,w=base_alpha.shape
    x,y=w//2,h//2
    assert base_alpha[y,x]==255,"Fixture center must be inside cloth"
    first.get_by_role("button",name="Maskeyi düzenle / yeniden giydir",exact=True).click()
    editor=first.locator(".mask-editor")
    canvas=editor.locator("canvas")
    expect(canvas).to_be_visible()
    expect(editor.get_by_role("status")).to_contain_text("Yeşil alan")
    before=canvas.evaluate("(c)=>c.toDataURL()")
    editor.get_by_role("button",name="Kumaş sil",exact=True).click()
    rect=canvas.bounding_box()
    def paint():
        canvas.click(position={"x":(x+.5)*rect["width"]/w,"y":(y+.5)*rect["height"]/h})
    paint()
    assert canvas.evaluate("(c)=>c.toDataURL()")!=before
    editor.get_by_role("button",name="Geri al",exact=True).click()
    assert canvas.evaluate("(c)=>c.toDataURL()")==before
    paint()
    editor.get_by_role("button",name="İlk maskeye dön",exact=True).click()
    assert canvas.evaluate("(c)=>c.toDataURL()")==before
    paint()
    # Exercise the positive brush, then undo it to keep the intended erasure.
    editor.get_by_role("button",name="Kumaş ekle",exact=True).click()
    erased=canvas.evaluate("(c)=>c.toDataURL()")
    paint()
    assert canvas.evaluate("(c)=>c.toDataURL()")!=erased
    editor.get_by_role("button",name="Geri al",exact=True).click()
    assert canvas.evaluate("(c)=>c.toDataURL()")==erased
    editor.screenshot(path=str(OUT/"brush-editor.png"))
    with page.expect_response(lambda r:r.url==URL+"/api/refit" and r.request.method=="POST",timeout=120000) as refit_response:
        editor.get_by_role("button",name="Düzenlenmiş maskeyle giydir",exact=True).click()
    res=refit_response.value
    assert res.ok,res.text()[:300]
    edited=res.json()
    expect(sections).to_have_count(2)
    expect(editor.get_by_role("status")).to_contain_text("İlk otomatik sonuç korundu")
    assert edited["report"]["neural_inference_executed"] is False
    assert edited["report"]["inference_ms"]==0
    changed=alpha(edited)
    assert changed[y,x]==0
    assert not np.any((changed>127)&(base_alpha<=127)),"Erase introduced new pixels"
    assert edited["report"]["mask_pixels"]<original["report"]["mask_pixels"]
    assert "11-male-avatar" in edited["images"] and "11-female-avatar" in edited["images"]
    # Verify the original result remains visible and the actual browser ZIP is valid.
    expect(first.get_by_text("Erkek avatar — deneysel",exact=True)).to_be_visible()
    with page.expect_download() as download:
        sections.nth(1).get_by_role("button",name="Tüm sonuçları ZIP indir",exact=True).click()
    download.value.save_as(str(OUT/"edited-report.zip"))
    with zipfile.ZipFile(OUT/"edited-report.zip") as z:
        assert z.testzip() is None
        assert z.read("06-cutout.png")==base64.b64decode(edited["images"]["06-cutout"])
        assert json.loads(z.read("report.json"))["neural_inference_executed"] is False
    editor.get_by_role("button",name="Kapat",exact=True).click()
    expect(editor).to_have_count(0)
    sections.nth(1).screenshot(path=str(OUT/"edited-result.png"))
    assert not errors,errors
    assert not foreign,foreign
    summary={"original_mask_pixels":original["report"]["mask_pixels"],
             "edited_mask_pixels":edited["report"]["mask_pixels"],
             "removed_pixels":int(((base_alpha>127)&(changed<=127)).sum()),
             "neural_inference_executed_on_refit":False,
             "browser_zip_verified":True,"original_result_retained":True,
             "page_errors":errors,"external_requests":foreign}
    (OUT/"summary.json").write_text(json.dumps(summary,indent=2))
    print("BROWSER_SMOKE_OK "+json.dumps(summary),flush=True)

def main():
    OUT.mkdir(parents=True,exist_ok=True)
    with (OUT/"server.log").open("w") as log:
        server=subprocess.Popen([sys.executable,"-m","uvicorn","studio.server:app","--host","127.0.0.1","--port","8765"],stdout=log,stderr=subprocess.STDOUT)
        try:
            deadline=time.monotonic()+40
            while True:
                if server.poll() is not None:raise RuntimeError("Local server exited")
                try:
                    with urllib.request.urlopen(URL+"/api/models",timeout=1) as r:
                        if r.status==200:break
                except OSError:pass
                if time.monotonic()>deadline:raise TimeoutError("Local server did not start")
                time.sleep(.25)
            with sync_playwright() as pw:
                browser=pw.chromium.launch(headless=True)
                page=browser.new_page(viewport={"width":1280,"height":900},accept_downloads=True)
                page.set_default_timeout(30000)
                try:browser_test(page)
                except Exception:
                    page.screenshot(path=str(OUT/"failure.png"))
                    raise
                finally:browser.close()
        finally:
            server.terminate()
            try:server.wait(timeout=10)
            except subprocess.TimeoutExpired:
                server.kill();server.wait()
if __name__=="__main__":main()
