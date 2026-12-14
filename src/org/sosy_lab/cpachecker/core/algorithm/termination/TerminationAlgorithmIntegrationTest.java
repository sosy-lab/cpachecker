// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.termination;

import org.junit.BeforeClass;
import org.junit.Test;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.util.test.IntegrationTestRunner;
import org.sosy_lab.cpachecker.util.test.IntegrationTestRunner.IntegrationTestResult;
import org.sosy_lab.cpachecker.util.test.TestUtils;

public class TerminationAlgorithmIntegrationTest {

  private static final String PROGRAM_DIR = "test/programs/simple/termination-unsigned/";

  @BeforeClass
  public static void requireExtendedTests() {
    IntegrationTestRunner.skipUnlessExtendedTestsEnabled();
  }

  private static IntegrationTestResult runLassoRankerAnalysis(String pProgram) throws Exception {
    Configuration config =
        TestUtils.configurationForTest()
            .loadFromFile("config/lassoRankerAnalysis.properties")
            .setOption("specification", "config/properties/termination.prp")
            .setOption("analysis.entryFunction", "main")
            .build();
    return IntegrationTestRunner.run(config, PROGRAM_DIR + pProgram);
  }

  @Test
  public void nonTerminationArgumentChangingUnsignedVariableIsRejected() throws Exception {
    runLassoRankerAnalysis("increment-wraps-around-true.c").assertIs(Result.UNKNOWN);
  }

  @Test
  public void nonTerminationArgumentKeepingUnsignedVariableIsAccepted() throws Exception {
    runLassoRankerAnalysis("unchanged-in-loop-false.c").assertIsUnsafe();
  }

  @Test
  public void nonTerminationArgumentChangingUnsignedVariableWithoutBranchIsAccepted()
      throws Exception {
    runLassoRankerAnalysis("counter-without-branch-false.c").assertIsUnsafe();
  }
}
