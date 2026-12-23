package sample;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.ImmutableList;

public interface Api {
    ImmutableList<JsonNode> nodes();
}
