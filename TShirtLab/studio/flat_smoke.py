"""Run real MobileSAM on the repository's existing standalone tee sample."""
import json
from pathlib import Path
from studio.pipeline import run,write_case
def main():
    data=Path("app/src/main/assets/sample/tee_sample.jpg").read_bytes()
    stages,meta=run(data,"flat","sam",point=[.5,.5],negative=[.02,.02])
    write_case(Path("studio/reports/flat-sample"),stages,meta)
    print(json.dumps(meta,indent=2))
    assert 0<meta["mask_pixels"]<meta["working_size"][0]*meta["working_size"][1]
    assert "09-shaped-fit" in stages
if __name__=="__main__":main()
