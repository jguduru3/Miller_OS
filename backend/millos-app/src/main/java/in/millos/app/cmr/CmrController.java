package in.millos.app.cmr;

import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/cmr")
public class CmrController {
  private final CmrService cmr;
  public CmrController(CmrService cmr) { this.cmr = cmr; }

  @GetMapping("/control-tower") @PreAuthorize("@perm.can('CMR','VIEW')")
  public List<CmrService.AgreementRisk> controlTower() { return cmr.controlTower(); }
}
