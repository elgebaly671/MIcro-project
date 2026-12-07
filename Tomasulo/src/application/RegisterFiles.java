package application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The integer and floating-point registers, with the current producer (Qi) for each. */
public final class RegisterFiles implements RegisterFileAccess {
    public record RegisterView(String name, Number value, String qi) {}

    private final Map<String, Register> registers = new LinkedHashMap<>();

    public RegisterFiles() {
        for (int i = 0; i < 32; i++) registers.put("R" + i, new Register(0L));
        for (int i = 0; i < 32; i++) registers.put("F" + i, new Register(0.0));
    }

    public RegisterFiles(RegisterFiles source) {
        source.registers.forEach((name, register) -> registers.put(name, new Register(register)));
    }

    public void setInitialInteger(int index, long value) {
        if (index == 0) return;
        register("R" + index).value = value;
    }

    public void setInitialFloat(int index, double value) {
        register("F" + index).value = value;
    }

    @Override
    public String getProducerTag(String name) {
        return register(name).qi();
    }

    @Override
    public double getValue(String name) {
        return readValue(name).doubleValue();
    }

    Number readValue(String name) {
        return register(name).value;
    }

    @Override
    public void setProducerTag(String name, String tag) {
        if ("R0".equals(name)) return;
        register(name).producers.add(Objects.requireNonNull(tag));
    }

    /** Accept a result from the shared bus, including results produced by load buffers. */
    public void receiveBroadcast(String tag, double value) {
        complete(tag, value);
    }

    void complete(String tag, Number value) {
        for (Map.Entry<String, Register> entry : registers.entrySet()) {
            Register register = entry.getValue();
            int writer = register.producers.indexOf(tag);
            if (writer < 0) continue;

            // Keep the newest completed value as the fallback if a younger rename is flushed.
            if (entry.getKey().startsWith("R")) {
                register.value = value.longValue();
            } else {
                register.value = value.doubleValue();
            }
            // A younger completion supersedes earlier writes, but their consumers may still need them.
            register.producers.subList(0, writer + 1).clear();
        }
    }

    /** Remove flushed producer tags so Qi points back to the surviving writer. */
    public void discardProducers(Collection<String> tags) {
        registers.values().forEach(register -> register.producers.removeAll(tags));
    }

    public List<RegisterView> rows() {
        return registers.entrySet().stream()
                .map(entry -> new RegisterView(entry.getKey(), entry.getValue().value, entry.getValue().qi()))
                .toList();
    }

    private Register register(String name) {
        Register register = registers.get(name);
        if (register == null) throw new IllegalArgumentException("Unknown register " + name);
        return register;
    }

    private static final class Register {
        private Number value;
        private final List<String> producers = new ArrayList<>();

        private Register(Number value) {
            this.value = value;
        }

        private Register(Register source) {
            this(source.value);
            producers.addAll(source.producers);
        }

        private String qi() {
            return producers.isEmpty() ? null : producers.get(producers.size() - 1);
        }
    }
}
