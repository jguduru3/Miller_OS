package in.millos.app.importer;

import in.millos.app.importer.ImportService.ImportRequest;
import in.millos.app.importer.ImportService.Result;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Spreadsheet imports. commit=false previews (nothing written); commit=true writes all rows or none. */
@RestController
@RequestMapping("/api/v1/import")
public class ImportController {
  private final ImportService i;
  public ImportController(ImportService i) { this.i = i; }

  @PostMapping("/parties") @PreAuthorize("@perm.can('SETTINGS','APPROVE') or @perm.can('PURCHASE','APPROVE')")
  public Result parties(@RequestBody ImportRequest b, @RequestParam(defaultValue = "false") boolean commit, Authentication who) { return i.parties(b, commit, who); }

  @PostMapping("/customers") @PreAuthorize("@perm.can('SALES','APPROVE')")
  public Result customers(@RequestBody ImportRequest b, @RequestParam(defaultValue = "false") boolean commit, Authentication who) { return i.customers(b, commit, who); }

  @PostMapping("/workers") @PreAuthorize("@perm.can('LABOUR','APPROVE')")
  public Result workers(@RequestBody ImportRequest b, @RequestParam(defaultValue = "false") boolean commit, Authentication who) { return i.workers(b, commit, who); }

  @PostMapping("/opening-stock") @PreAuthorize("@perm.can('INVENTORY','APPROVE')")
  public Result openingStock(@RequestBody ImportRequest b, @RequestParam(defaultValue = "false") boolean commit, Authentication who) { return i.openingStock(b, commit, who); }
}
