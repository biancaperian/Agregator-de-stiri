import java.util.ArrayList;
import java.util.List;

// Clasă simplă pentru stocarea datelor unui articol
public class Article {
    public String uuid;
    public String title;
    public String author;
    public String url;
    public String text;
    public String published;
    public List<String> categories = new ArrayList<>();
    public String language;

    // Putem adăuga un constructor gol explicit pentru claritate (Jackson îl folosește oricum)
    public Article() {}
}