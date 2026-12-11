"""
Runs Test_BDO.sql on one scan and prints what can be crafted, as CSV.

    python mathCalc/craftable.py Screenshots/Uploads/results/<scan>-totals.csv
"""
import csv
import json
import sqlite3
import sys
from pathlib import Path

PROJECT = Path(__file__).resolve().parent.parent


def load(name, key):
    return json.loads((PROJECT / name).read_text(encoding="utf-8-sig"))[key]


def insert(db, table, columns, rows):
    marks = ", ".join("?" for _ in columns)
    db.executemany(f"INSERT INTO {table} VALUES ({marks})", [[row[c] for c in columns] for row in rows])


def main():
    db = sqlite3.connect(":memory:")
    db.executescript("""
        CREATE TABLE Materials(item_ID int, item_name text, item_type text, item_group int, item_worth int);
        CREATE TABLE Recipes(recipe_id text, recipe_name text, produced_item_name text, produced_item_id int,
                             produced_amount real, ingredient_name text, ingredient_id int, ingredient_amount int);
        CREATE TABLE Recipe_Products(item_ID int, item_name text);
        CREATE TABLE Swap_Groups(group_id int, item_id int, item_name text, item_value real);
        CREATE TABLE Recipe_Swaps(recipe_id text, ingredient_id int, group_id int, needed_value int);
        CREATE TABLE UserInput(item int, quantity int);
    """)
    materials = load("Materials_Updated.json", "Materials")
    insert(db, "Materials", ["item_ID", "item_name", "item_type", "item_group", "item_worth"], materials)
    # cooking and alchemy, then processing
    recipes = load("Recipes_Updated.json", "Recipes") + load("Recipes_Processing.json", "Recipes")
    insert(db, "Recipes", ["recipe_id", "recipe_name", "produced_item_name", "produced_item_id", "produced_amount",
                           "ingredient_name", "ingredient_id", "ingredient_amount"], recipes)
    insert(db, "Recipe_Products", ["item_ID", "item_name"], load("Recipe_Products.json", "Recipe_Products"))

    swaps = load("Ingredient_Swaps.json", "Swap_Groups")
    insert(db, "Swap_Groups", ["group_id", "item_id", "item_name", "item_value"], swaps)
    insert(db, "Recipe_Swaps", ["recipe_id", "ingredient_id", "group_id", "needed_value"],
           load("Ingredient_Swaps.json", "Recipe_Swaps"))

    # the scan has names, the SQL needs ids (a few items share a name)
    ids = {}
    for name, item in ([(m["item_name"], m["item_ID"]) for m in materials] + [(s["item_name"], s["item_id"]) for s in swaps]
                       + [(r["ingredient_name"], r["ingredient_id"]) for r in recipes]):
        ids.setdefault(name.lower(), set()).add(item)
    with open(sys.argv[1], encoding="utf-8-sig", newline="") as scan:
        for row in csv.DictReader(scan):
            for item in ids.get(row["item"].lower(), ()):
                db.execute("INSERT INTO UserInput VALUES (?, ?)", (item, int(row["total"])))

    db.executescript((PROJECT / "Test_BDO.sql").read_text(encoding="utf-8-sig"))

    out = csv.writer(sys.stdout, lineterminator="\n")
    out.writerow(["type", "recipe_id", "item_id", "item_name", "quantity", "crafts", "ingredient_id"])
    out.writerows(db.execute("SELECT 'made', recipe_id, item_id, item_name, quantity, CAST(crafts AS int), '' FROM DataOutput"))
    out.writerows(db.execute("SELECT 'bonus', recipe_id, item_id, item_name, quantity, '', '' FROM DataBonus"))
    out.writerows(db.execute("SELECT 'missing', recipe_id, item_id, item_name, quantity, CAST(crafts AS int), '' FROM DataMissing"))
    out.writerows(db.execute("SELECT 'need', recipe_id, missing_id, missing_name, CAST(missing_quantity AS int), '', '' FROM DataMissing"))
    # what can fill each ingredient, best choice first
    out.writerows(db.execute("""
        SELECT 'option', recipe_id, item_id, item_name, CAST(per_craft AS int), '', ingredient_id FROM CraftOptions
        WHERE enough_for >= 1
        ORDER BY recipe_id, ingredient_id, CASE WHEN item_id = ingredient_id THEN 0 ELSE 1 END, per_craft DESC, item_id"""))


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("Usage: python mathCalc/craftable.py <scan>-totals.csv")
    sys.stdout.reconfigure(encoding="utf-8")
    main()
