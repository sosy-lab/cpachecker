// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2025 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.Preconditions;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSortedSet;
import com.google.common.hash.Hashing;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.core.algorithm.Algorithm.AlgorithmStatus;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.distributed_cpa.DistributedConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.distributed_cpa.operators.serialize.SerializeOperator;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.Precision;
import org.sosy_lab.cpachecker.cpa.block.BlockState;
import org.sosy_lab.cpachecker.cpa.pathrestriction.DecisionGraph;

/**
 * Abstract base class for messages used in distributed summary synthesis. Each message has a sender
 * ID, a type, a timestamp, and content. The content is a flat map of key-value pairs, where keys
 * can be hierarchical using dot notation.
 */
public abstract class DssMessage {

  public enum DssMessageType {
    POST_CONDITION,
    VIOLATION_CONDITION,
    EXCEPTION,
    RESULT,
    WITNESS
  }

  private static class DssMessageProxy {
    private final ImmutableMap<String, String> header;
    private final ImmutableMap<String, String> content;

    @JsonCreator
    DssMessageProxy(
        @JsonProperty(DSS_MESSAGE_HEADER_ID) Map<String, String> pHeader,
        @JsonProperty(DSS_MESSAGE_CONTENT_ID) Map<String, String> pContent) {
      Preconditions.checkNotNull(pHeader, "Message JSON does not contain header");
      Preconditions.checkNotNull(pContent, "Message JSON does not contain content");
      header = ImmutableMap.copyOf(pHeader);
      content = ImmutableMap.copyOf(pContent);
    }

    private ImmutableMap<String, String> getHeader() {
      return header;
    }

    private ImmutableMap<String, String> getContent() {
      return content;
    }
  }

  public static final String DSS_MESSAGE_HEADER_ID = "header";
  public static final String DSS_MESSAGE_CONTENT_ID = "content";

  public static final String DSS_MESSAGE_HEADER_SENDER_ID_KEY = "senderId";
  public static final String DSS_MESSAGE_HEADER_TYPE_KEY = "messageType";
  public static final String DSS_MESSAGE_HEADER_TIMESTAMP_KEY = "timestamp";
  public static final String DSS_MESSAGE_HEADER_IDENTIFIER_KEY = "identifier";

  private final String senderId;
  private final DssMessageType type;
  private final Instant timestamp;
  private final ImmutableMap<String, String> content;

  /**
   * Creates a new message with the given sender ID, type, and content.
   *
   * @param pSenderId the ID of the sender
   * @param pType the type of the message
   * @param pContent the content of the message
   */
  DssMessage(String pSenderId, DssMessageType pType, Map<String, String> pContent) {
    this(pSenderId, pType, pContent, Instant.now());
  }

  DssMessage(
      String pSenderId, DssMessageType pType, Map<String, String> pContent, Instant pTimestamp) {
    checkArgument(isValid(pContent), "Invalid content for message type: %s", pType);
    senderId = pSenderId;
    type = pType;
    timestamp = pTimestamp;
    content = ImmutableMap.copyOf(pContent);
  }

  /**
   * Checks whether the given content is valid for this message type.
   *
   * @param pContent the content to check
   * @return true if the content is valid, false otherwise
   */
  abstract boolean isValid(Map<String, String> pContent);

  public final Instant getTimestamp() {
    return timestamp;
  }

  public final DssMessageType getType() {
    return type;
  }

  public final String getSenderId() {
    return senderId;
  }

  private ContentReader getArbitraryContent(String pKey) {
    checkArgument(
        type == DssMessageType.POST_CONDITION
            || type == DssMessageType.VIOLATION_CONDITION
            || type == DssMessageType.WITNESS,
        "Cannot get content for type: %s",
        type);
    Map<String, String> stateContent = ContentReader.read(content).pushLevel(pKey).getContent();
    checkState(!stateContent.isEmpty(), "State content cannot be empty for key %s.", pKey);
    checkState(
        stateContent.values().stream().noneMatch(Objects::isNull),
        "Null values are not allowed in content.");
    return ContentReader.read(stateContent);
  }

  /**
   * Get the number of contained states in this message, if any.
   *
   * @return An OptionalInt containing the number of states, or empty if not present.
   */
  public final OptionalInt getNumberOfContainedStates() {
    if (content.containsKey(DistributedConfigurableProgramAnalysis.MULTIPLE_STATES_KEY)) {
      return OptionalInt.of(
          Integer.parseInt(
              Objects.requireNonNull(
                  content.get(DistributedConfigurableProgramAnalysis.MULTIPLE_STATES_KEY))));
    }
    return OptionalInt.empty();
  }

  public final DssMessage advance(String pPrefix) {
    Map<String, String> prefixContent = ContentReader.read(content).pushLevel(pPrefix).getContent();
    ImmutableMap.Builder<String, String> advanced = ImmutableMap.builder();
    advanced.putAll(content).putAll(prefixContent);
    return new DssMessage(senderId, type, advanced.buildOrThrow()) {
      @Override
      boolean isValid(Map<String, String> pContent) {
        return DssMessage.this.isValid(pContent);
      }
    };
  }

  public final ContentReader getAbstractStateContent(Class<? extends AbstractState> pType) {
    return getArbitraryContent(pType.getName());
  }

  public final ContentReader getPrecisionContent(Class<? extends Precision> pPrecision) {
    return getArbitraryContent(pPrecision.getName());
  }

  public final Result getResult() {
    checkArgument(type == DssMessageType.RESULT, "Cannot get content for type: " + "%s", type);
    return Result.valueOf(
        Preconditions.checkNotNull(
            content.get(DssResultMessage.DSS_MESSAGE_RESULT_KEY),
            "Result content is missing in message: %s",
            this));
  }

  public final DssWitnessMessage.WitnessType getWitnessType() {
    checkArgument(type == DssMessageType.WITNESS, "Cannot get content for type: %s", type);
    return DssWitnessMessage.WitnessType.valueOf(
        Preconditions.checkNotNull(
            content.get(DssWitnessMessage.DSS_MESSAGE_WITNESS_TYPE_KEY),
            "Witness type is missing in message: %s",
            this));
  }

  public final DecisionGraph getViolationPath() {
    checkArgument(
        getWitnessType() == DssWitnessMessage.WitnessType.VIOLATION,
        "Cannot get violation path for witness type: %s",
        type);
    return DecisionGraph.deserialize(
        Preconditions.checkNotNull(
            content.get(DssWitnessMessage.DSS_MESSAGE_VIOLATION_PATH_KEY),
            "No violation path present in witness message: %s",
            this));
  }

  public final String extractBlockStateWitnessString() {
    checkArgument(
        type == DssMessageType.VIOLATION_CONDITION, "Cannot get content for type: " + "%s", type);

    checkState(getNumberOfContainedStates().orElse(-1) >= 1, "No state to extract witness from");

    return ContentReader.read(content)
        .pushLevel(BlockState.class.getName())
        .pushLevel(SerializeOperator.STATE_KEY + 0)
        .get(SerializeOperator.STATE_KEY);
  }

  /**
   * Whether the sender reports the end of its block as unreachable, i.e., its postcondition is
   * {@code false} and successor blocks must not be entered through it.
   *
   * <p>This is an explicit flag on purpose. It must not be inferred from the states the message
   * carries: the most general (top) state is a perfectly valid postcondition for a block whose end
   * is reachable but unconstrained, and treating it as a marker would silently discard it.
   *
   * @return whether this message reports an unreachable block end
   */
  public final boolean indicatesUnreachableBlockEnd() {
    checkArgument(type == DssMessageType.POST_CONDITION, "Cannot get content for type: %s", type);
    return Boolean.parseBoolean(
        content.get(DssMessageFactory.DSS_MESSAGE_UNREACHABLE_BLOCK_END_KEY));
  }

  /**
   * The stamp of each enclosing loop head under which the sender computed this postcondition. A
   * loop head drops postconditions from its loop body that were computed from another entry.
   */
  public final ImmutableMap<String, String> getLoopStamps() {
    checkArgument(type == DssMessageType.POST_CONDITION, "Cannot get content for type: %s", type);
    String epochs = content.get(DssMessageFactory.DSS_MESSAGE_LOOP_STAMPS_KEY);
    if (epochs == null) {
      return ImmutableMap.of();
    }
    ImmutableMap.Builder<String, String> result = ImmutableMap.builder();
    for (String entry : Splitter.on(DssMessageFactory.LOOP_STAMP_SEPARATOR).split(epochs)) {
      // block IDs may contain '=', stamps do not
      int separator = entry.lastIndexOf('=');
      result.put(entry.substring(0, separator), entry.substring(separator + 1));
    }
    return result.buildOrThrow();
  }

  /**
   * Short hashes of the predicates of the precision this postcondition was computed with, or a
   * marker of the sender for an unreachable block end. A postcondition can only become stronger if
   * a precision on the way to it gained predicates or the sender's block end became unreachable, so
   * this set grows on every strengthening, but not when the postcondition only grows.
   */
  public final ImmutableSortedSet<String> precisionFingerprint() {
    if (indicatesUnreachableBlockEnd()) {
      return ImmutableSortedSet.of(shortHash("unreachable\0" + senderId));
    }
    ImmutableSortedSet.Builder<String> parts = ImmutableSortedSet.naturalOrder();
    content.forEach((key, value) -> {
      if (key.contains("Precision")) {
        // drop the index of the state, which depends on the order of the states
        String location = key.substring(key.indexOf('.') + 1);
        Splitter.on(DssMessageFactory.LOOP_STAMP_SEPARATOR)
            .split(value)
            .forEach(predicate -> parts.add(shortHash(location + '\0' + predicate)));
      }
    });
    return parts.build();
  }

  private static String shortHash(String pText) {
    return Hashing.murmur3_128().hashString(pText, UTF_8).toString().substring(0, 12);
  }

  public final AlgorithmStatus getAlgorithmStatus() {
    checkArgument(
        type == DssMessageType.POST_CONDITION || type == DssMessageType.VIOLATION_CONDITION,
        "Cannot get content for type: %s",
        type);
    ContentReader reader =
        ContentReader.read(content).pushLevel(DssMessageFactory.DSS_MESSAGE_STATUS_KEY);
    boolean checkedProperty =
        Boolean.parseBoolean(reader.get(DssMessageFactory.DSS_MESSAGE_PROPERTY_KEY));
    if (!checkedProperty) {
      return AlgorithmStatus.NO_PROPERTY_CHECKED;
    } else {
      boolean isSound = Boolean.parseBoolean(reader.get(DssMessageFactory.DSS_MESSAGE_SOUND_KEY));
      boolean isPrecise =
          Boolean.parseBoolean(reader.get(DssMessageFactory.DSS_MESSAGE_PRECISE_KEY));
      if (isSound && isPrecise) {
        return AlgorithmStatus.SOUND_AND_PRECISE;
      } else if (isSound) {
        return AlgorithmStatus.SOUND_AND_IMPRECISE;
      } else if (isPrecise) {
        return AlgorithmStatus.UNSOUND_AND_PRECISE;
      } else {
        return AlgorithmStatus.UNSOUND_AND_IMPRECISE;
      }
    }
  }

  public final String getExceptionMessage() {
    checkArgument(type == DssMessageType.EXCEPTION, "Cannot get content for type: " + "%s", type);
    return Preconditions.checkNotNull(
        content.get(DssExceptionMessage.DSS_MESSAGE_EXCEPTION_KEY),
        "Exception message is missing in message: %s",
        this);
  }

  /**
   * Convert the message to a JSON representation with an identifier.
   *
   * @param pIdentifier A unique identifier indicating a set of messages that belong together. All
   *     messages produced in one run of DSS should have the same identifier. This simplifies the
   *     separation of old and new messages after the analysis, especially, .
   * @param pCompress whether to dictionary-encode repeated content
   * @return JSON representation of the message.
   */
  @SuppressWarnings("JavaInstantGetSecondsGetNano")
  public final ImmutableMap<String, ImmutableMap<String, String>> asJsonWithIdentifier(
      int pIdentifier, boolean pCompress) {
    ImmutableMap.Builder<String, String> header =
        ImmutableMap.<String, String>builder()
            .put(DSS_MESSAGE_HEADER_SENDER_ID_KEY, getSenderId())
            .put(DSS_MESSAGE_HEADER_TYPE_KEY, getType().name())
            .put(
                DSS_MESSAGE_HEADER_TIMESTAMP_KEY,
                Long.toString(
                    getTimestamp().getEpochSecond() * 1_000_000_000L + getTimestamp().getNano()))
            .put(DSS_MESSAGE_HEADER_IDENTIFIER_KEY, Integer.toString(pIdentifier));
    return ImmutableMap.<String, ImmutableMap<String, String>>builder()
        .put(DSS_MESSAGE_HEADER_ID, header.buildOrThrow())
        .put(DSS_MESSAGE_CONTENT_ID, pCompress ? MessageContentDictionary.encode(content) : content)
        .buildOrThrow();
  }

  public final ImmutableMap<String, ImmutableMap<String, String>> asJson() {
    return asJsonWithIdentifier(0, true);
  }

  public static DssMessage fromJson(Path pJson) throws IOException {
    ObjectMapper mapper = new ObjectMapper();
    DssMessageProxy proxy = mapper.readValue(pJson.toFile(), DssMessageProxy.class);
    ImmutableMap<String, ImmutableMap<String, String>> json =
        ImmutableMap.of(
            DSS_MESSAGE_HEADER_ID, ImmutableMap.copyOf(proxy.getHeader()),
            DSS_MESSAGE_CONTENT_ID, ImmutableMap.copyOf(proxy.getContent()));
    return fromJson(json);
  }

  public static DssMessage fromJson(ImmutableMap<String, ImmutableMap<String, String>> pJson) {
    ImmutableMap<String, String> header =
        Objects.requireNonNull(
            pJson.get(DSS_MESSAGE_HEADER_ID), "Message JSON does not contain header: " + pJson);
    ImmutableMap<String, String> content =
        Objects.requireNonNull(
            pJson.get(DSS_MESSAGE_CONTENT_ID), "Message JSON does not contain content: " + pJson);

    content = MessageContentDictionary.decode(content);

    String senderId = header.get(DSS_MESSAGE_HEADER_SENDER_ID_KEY);
    DssMessageType type = DssMessageType.valueOf(header.get(DSS_MESSAGE_HEADER_TYPE_KEY));
    String serializedTimestamp = header.get(DSS_MESSAGE_HEADER_TIMESTAMP_KEY);
    Instant timestamp = Instant.now();
    if (serializedTimestamp != null) {
      long nanos = Long.parseLong(serializedTimestamp);
      timestamp = Instant.ofEpochSecond(nanos / 1_000_000_000L, nanos % 1_000_000_000L);
    }

    return switch (type) {
      case POST_CONDITION -> new DssPostConditionMessage(senderId, content, timestamp);
      case VIOLATION_CONDITION -> new DssViolationConditionMessage(senderId, content, timestamp);
      case EXCEPTION -> new DssExceptionMessage(senderId, content, timestamp);
      case RESULT -> new DssResultMessage(senderId, content, timestamp);
      case WITNESS -> new DssWitnessMessage(senderId, content, timestamp);
    };
  }
}
