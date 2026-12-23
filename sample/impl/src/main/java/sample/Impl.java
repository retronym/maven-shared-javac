package sample;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import lombok.Value;

@Value
public class Impl implements Api {
    String name;

    @Override
    public ImmutableList<JsonNode> nodes() {
        return ImmutableList.of(new ObjectMapper().createObjectNode().put("name", name));
    }
}
