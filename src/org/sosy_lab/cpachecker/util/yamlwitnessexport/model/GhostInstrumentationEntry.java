// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.yamlwitnessexport.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.List;
import java.util.Objects;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.YAMLWitnessExpressionType;

/**
 * An entry of a correctness witness that declares ghost variables and the ghost updates that change
 * them, see the {@code ghost_instrumentation} entry type of the witness format, which exists since
 * version 2.1. Other entries of the witness, e.g. location invariants, may refer to the ghost
 * variables.
 *
 * <p>A ghost update is performed atomically together with the action that leaves its location.
 */
@JsonPropertyOrder({"entry_type", "metadata", "content"})
public class GhostInstrumentationEntry extends AbstractEntry {

  private static final String GHOST_INSTRUMENTATION_ENTRY_IDENTIFIER = "ghost_instrumentation";

  /** The only scope that the witness format currently allows for ghost variables. */
  public static final String GLOBAL_SCOPE = "global";

  @JsonProperty("metadata")
  private final MetadataRecord metadata;

  @JsonProperty("content")
  private final GhostInstrumentationContent content;

  public GhostInstrumentationEntry(
      @JsonProperty("metadata") MetadataRecord pMetadata,
      @JsonProperty("content") GhostInstrumentationContent pContent) {
    super(GHOST_INSTRUMENTATION_ENTRY_IDENTIFIER);
    metadata = pMetadata;
    content = pContent;
  }

  public MetadataRecord getMetadata() {
    return metadata;
  }

  public GhostInstrumentationContent getContent() {
    return content;
  }

  @Override
  public int hashCode() {
    return Objects.hash(super.hashCode(), metadata, content);
  }

  @Override
  public boolean equals(@Nullable Object pOther) {
    if (this == pOther) {
      return true;
    }
    return pOther instanceof GhostInstrumentationEntry other
        && Objects.equals(metadata, other.metadata)
        && Objects.equals(content, other.content);
  }

  /**
   * The declarations of all ghost variables, and the updates of them.
   *
   * @param ghostVariables the declarations, each name is unique across the witness
   * @param ghostUpdates the updates, those for the same location are performed in the order of this
   *     list
   */
  @JsonPropertyOrder({"ghost_variables", "ghost_updates"})
  public record GhostInstrumentationContent(
      @JsonProperty("ghost_variables") List<GhostVariableRecord> ghostVariables,
      @JsonProperty("ghost_updates") List<GhostUpdateRecord> ghostUpdates) {}

  /**
   * The declaration of a ghost variable.
   *
   * @param name a C identifier that the program does not use
   * @param type a C type that is known in the program, e.g. {@code int}
   * @param scope the scope of the variable, currently always {@link #GLOBAL_SCOPE}
   * @param initial the value the variable has right after the global program variables are
   *     initialized
   */
  @JsonPropertyOrder({"name", "type", "scope", "initial"})
  public record GhostVariableRecord(
      @JsonProperty("name") String name,
      @JsonProperty("type") String type,
      @JsonProperty("scope") String scope,
      @JsonProperty("initial") GhostExpressionRecord initial) {

    public static GhostVariableRecord global(String pName, String pType, String pInitialValue) {
      return new GhostVariableRecord(
          pName, pType, GLOBAL_SCOPE, GhostExpressionRecord.cExpression(pInitialValue));
    }
  }

  /**
   * The ghost updates that are performed when control leaves {@code location}.
   *
   * @param location the location of the action that the updates are performed together with
   * @param updates the updates, performed in the order of this list
   */
  @JsonPropertyOrder({"location", "updates"})
  public record GhostUpdateRecord(
      @JsonProperty("location") LocationRecord location,
      @JsonProperty("updates") List<GhostVariableUpdateRecord> updates) {}

  /**
   * The assignment of {@code value} to the ghost variable {@code variable}, i.e. {@code variable =
   * value;}.
   */
  @JsonPropertyOrder({"variable", "value", "format"})
  public record GhostVariableUpdateRecord(
      @JsonProperty("variable") String variable,
      @JsonProperty("value") String value,
      @JsonProperty("format") YAMLWitnessExpressionType format) {

    public static GhostVariableUpdateRecord cExpression(String pVariable, String pValue) {
      return new GhostVariableUpdateRecord(pVariable, pValue, YAMLWitnessExpressionType.C);
    }
  }

  /** An expression, e.g. the initial value of a ghost variable. */
  @JsonPropertyOrder({"value", "format"})
  public record GhostExpressionRecord(
      @JsonProperty("value") String value,
      @JsonProperty("format") YAMLWitnessExpressionType format) {

    public static GhostExpressionRecord cExpression(String pValue) {
      return new GhostExpressionRecord(pValue, YAMLWitnessExpressionType.C);
    }
  }
}
