// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.location;

import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.core.AnalysisDirection;

/** Chooses how the location CPAs create their states. */
@Options(prefix = "cpa.location")
final class LocationStateOptions {

  @Option(
      secure = true,
      description =
          "Create the location state of a CFA node when the analysis first reaches the node,"
              + " instead of creating the states of all nodes at the start. This saves memory if"
              + " many location CPAs exist for the same CFA and each of them reaches only a small"
              + " part of it, like the block analyses of distributed summary synthesis.")
  private boolean lazyStates = false;

  private LocationStateOptions(Configuration pConfig) throws InvalidConfigurationException {
    pConfig.inject(this);
  }

  static LocationStateProvider createProvider(
      CFA pCfa, AnalysisDirection pDirection, Configuration pConfig)
      throws InvalidConfigurationException {
    return new LocationStateOptions(pConfig).lazyStates
        ? new LazyLocationStateFactory(pCfa, pDirection, pConfig)
        : new LocationStateFactory(pCfa, pDirection, pConfig);
  }
}
