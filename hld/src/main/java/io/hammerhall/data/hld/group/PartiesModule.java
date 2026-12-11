package io.hammerhall.data.hld.group;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.hld.verify.SourceRefs;

import java.io.IOException;
import java.util.List;

/**
 * Контрагенты и договоры — пишутся перед книгой: договоры появляются и у модулей после группы (аренда, займы
 * казначейства), а ссылки книги на них проверяются сразу.
 */
public final class PartiesModule implements Module {
    @Override
    public String name() {
        return "parties";
    }

    @Override
    public List<String> requires() {
        return List.of("close");
    }

    @Override
    public List<String> tables() {
        return List.of("counterparties", "contracts");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Refs refs = ctx.get(Refs.KEY);
        TableSink c = ctx.sink("counterparties");
        SourceRefs sources = SourceRefs.of(ctx);
        for (Object[] r : refs.cpRows) {
            c.add(r);
            sources.add("counterparties", (String) r[13], (String) r[14], (String) r[15], false);
        }
        c.close();
        TableSink k = ctx.sink("contracts");
        for (Object[] r : refs.ctRows) k.add(r);
        k.close();
    }
}
