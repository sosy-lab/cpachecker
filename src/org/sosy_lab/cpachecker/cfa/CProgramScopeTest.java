// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cfa;

import static com.google.common.truth.Truth.assertThat;

import org.junit.Test;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.util.test.TestCfaUtils;

public class CProgramScopeTest {

  @Test
  public void typeNameDenotesNoVariable() throws Exception {
    CProgramScope scope =
        new CProgramScope(
            TestCfaUtils.makeCfaFromString(
                """
                struct node {
                  struct node *next;
                };
                typedef int number;
                struct node *list;
                int main(void) {
                  return 0;
                }
                """),
            LogManager.createTestLogManager());

    assertThat(scope.lookupVariable("list")).isNotNull();
    assertThat(scope.lookupVariable("node")).isNull();
    assertThat(scope.lookupVariable("number")).isNull();
    assertThat(scope.withFunctionScope("main").lookupVariable("node")).isNull();
    assertThat(scope.lookupType("struct node")).isNotNull();
  }
}
