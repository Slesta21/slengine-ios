"""What is new, for the app and for android.json. If the published version already said the same, nobody wrote
anything new: then the text is emptied and the app shows "Small fixes"."""
import json, sys, urllib.request

FILE = "app/src/main/assets/neu.json"
URL = "https://github.com/Slesta21/slengine-ios/releases/download/android-latest/android.json"


def fresh(own, published):
    return {} if own and own == published else own


if __name__ == "__main__":
    own = json.load(open(FILE, encoding="utf-8"))
    try:
        published = json.load(urllib.request.urlopen(URL, timeout=20)).get("news")
    except Exception as e:
        print("::warning::The published version cannot be read:", e)
        published = None
    news = fresh(own, published)
    json.dump(news, open(FILE, "w", encoding="utf-8"), ensure_ascii=False)
    print("News:", news.get("en", "Small fixes"))
