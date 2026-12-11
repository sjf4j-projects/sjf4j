import java.util.*;
import java.security.MessageDigest;
import org.sjf4j.testbench.binding.fabien.FabienBindings;
import org.sjf4j.testbench.model.fabien.Users;

class UsersWriteSmoke {
    public static void main(String[] args) throws Exception {
        var writer = FabienBindings.writer(args[0], "compiled", "users", "pojo");
        var users = Users.sample();
        var first = users.getUsers().get(0);
        for (int i = 0; i < 4; i++) {
            if (i == 1) first.setTags(new LinkedList<>(Arrays.asList("a", null, "雪")));
            if (i == 2) first.setTags(null);
            if (i == 3) first.setTags(Collections.emptyList());
            System.out.println(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(writer.write(users))));
        }
    }
}
