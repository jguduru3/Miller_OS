package in.millos.domain.qc;

import java.util.List;

public record QcResult(Verdict verdict, List<Breach> breaches) {}
