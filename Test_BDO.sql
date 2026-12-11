-- DROP TABLE IF EXISTS Materials;
-- DROP TABLE IF EXISTS Recipes;
-- DROP TABLE IF EXISTS Recipe_Products;
-- DROP TABLE IF EXISTS Swap_Groups;
-- DROP TABLE IF EXISTS Recipe_Swaps;
-- DROP TABLE IF EXISTS UserInput;
DROP TABLE IF EXISTS CraftOptions;
DROP TABLE IF EXISTS DataOutput;
DROP TABLE IF EXISTS DataBonus;
DROP TABLE IF EXISTS DataUsed;
DROP TABLE IF EXISTS DataMissing;

-- CREATE TABLE Materials(item_ID int PRIMARY KEY, item_name varchar(500), item_type varchar(500), item_group int, item_worth int);
-- CREATE TABLE Recipes(recipe_id text, recipe_name text, produced_item_name text, produced_item_id int, produced_amount decimal(8,4), ingredient_name text, ingredient_id int, ingredient_amount int);
-- CREATE TABLE Recipe_Products(item_ID int, item_name varchar(500));
-- CREATE TABLE Swap_Groups(group_id int, item_id int, item_name varchar(500), item_value decimal(4,2));
-- CREATE TABLE Recipe_Swaps(recipe_id text, ingredient_id int, group_id int, needed_value int);
-- CREATE TABLE UserInput(item int, quantity int);

-- every storage item that can fill each ingredient, and how many crafts it is enough for
CREATE TABLE CraftOptions(recipe_id text, ingredient_id int, item_id int, item_name text, per_craft int, enough_for int);

-- what can be crafted: how many crafts, and how many items that makes on average
CREATE TABLE DataOutput(recipe_id text, item_id int, item_name text, crafts int, quantity decimal(14,2));
-- crafts you have everything for except one ingredient, and how much of it to get
CREATE TABLE DataMissing(recipe_id text, item_id int, item_name text, crafts int, quantity decimal(14,2), missing_id int, missing_name text, missing_quantity int);
-- extra items those crafts give by chance
CREATE TABLE DataBonus(recipe_id text, item_id int, item_name text, quantity decimal(14,2));
-- storage items those crafts use up
CREATE TABLE DataUsed(recipe_id text, item_id int, item_name text, quantity int);

-- LOAD DATA LOCAL INFILE "/exampleFilePath.../Materials.something" INTO TABLE Materials;
-- LOAD DATA LOCAL INFILE "/exampleFilePath.../Recipes.something" INTO TABLE Recipes;
-- LOAD DATA LOCAL INFILE "/exampleFilePath.../Recipe_Products.something" INTO TABLE Recipe_Products;
-- LOAD DATA LOCAL INFILE "/exampleFilePath.../Screenshot_Data.something" INTO TABLE UserInput;

-- mathCalc/craftable.py fills these tables and runs this file after every scan
-- Tested in SQLite, and written to also run in MySQL (DBeaver)

DELETE FROM UserInput
WHERE item NOT IN (SELECT item_id FROM Materials)
AND item NOT IN (SELECT ingredient_id FROM Recipes)
AND item NOT IN (SELECT item_id FROM Swap_Groups);

-- ingredients that have to be that exact item
INSERT INTO CraftOptions
SELECT r.recipe_id, r.ingredient_id, ui.item, r.ingredient_name, r.ingredient_amount,
       FLOOR(ui.quantity / r.ingredient_amount)
FROM Recipes r
JOIN UserInput ui ON ui.item = r.ingredient_id
LEFT JOIN Recipe_Swaps s ON s.recipe_id = r.recipe_id AND s.ingredient_id = r.ingredient_id
WHERE r.produced_item_name = r.recipe_name
AND s.recipe_id IS NULL;

-- ingredients that can be swapped, better items are worth more so you need fewer
INSERT INTO CraftOptions
SELECT s.recipe_id, s.ingredient_id, g.item_id, g.item_name, CEIL(1.0 * s.needed_value / g.item_value),
       FLOOR(ui.quantity / CEIL(1.0 * s.needed_value / g.item_value))
FROM Recipe_Swaps s
JOIN Swap_Groups g ON g.group_id = s.group_id
JOIN UserInput ui ON ui.item = g.item_id;

-- The ingredient you have the least of decides how many times you can craft
-- The main item has the same name as its recipe, everything else it makes is a bonus
INSERT INTO DataOutput
SELECT r.recipe_id, r.produced_item_id, r.produced_item_name, MIN(COALESCE(o.total, 0)),
       MIN(COALESCE(o.total, 0)) * r.produced_amount
FROM Recipes r
LEFT JOIN (
    SELECT recipe_id, ingredient_id, SUM(enough_for) AS total
    FROM CraftOptions
    GROUP BY recipe_id, ingredient_id
) o ON o.recipe_id = r.recipe_id AND o.ingredient_id = r.ingredient_id
WHERE r.produced_item_name = r.recipe_name
GROUP BY r.recipe_id, r.produced_item_id, r.produced_item_name, r.produced_amount
HAVING MIN(COALESCE(o.total, 0)) >= 1;

-- Only one ingredient is missing, the others decide how many times you could craft
INSERT INTO DataMissing
SELECT m.recipe_id, r.produced_item_id, r.produced_item_name, m.crafts, m.crafts * r.produced_amount,
       r.ingredient_id, r.ingredient_name, m.crafts * r.ingredient_amount
FROM (
    SELECT r.recipe_id, MIN(CASE WHEN o.total >= 1 THEN o.total END) AS crafts
    FROM Recipes r
    LEFT JOIN (
        SELECT recipe_id, ingredient_id, SUM(enough_for) AS total
        FROM CraftOptions
        GROUP BY recipe_id, ingredient_id
    ) o ON o.recipe_id = r.recipe_id AND o.ingredient_id = r.ingredient_id
    WHERE r.produced_item_name = r.recipe_name
    GROUP BY r.recipe_id
    HAVING SUM(CASE WHEN COALESCE(o.total, 0) >= 1 THEN 0 ELSE 1 END) = 1 AND COUNT(*) > 1
) m
JOIN Recipes r ON r.recipe_id = m.recipe_id
LEFT JOIN (
    SELECT recipe_id, ingredient_id, SUM(enough_for) AS total
    FROM CraftOptions
    GROUP BY recipe_id, ingredient_id
) o ON o.recipe_id = r.recipe_id AND o.ingredient_id = r.ingredient_id
WHERE r.produced_item_name = r.recipe_name
AND COALESCE(o.total, 0) < 1;

INSERT INTO DataBonus
SELECT DISTINCT r.recipe_id, r.produced_item_id, r.produced_item_name, o.crafts * r.produced_amount
FROM Recipes r
JOIN (
    SELECT recipe_id, crafts FROM DataOutput
    UNION ALL
    SELECT recipe_id, crafts FROM DataMissing
) o ON o.recipe_id = r.recipe_id
WHERE r.produced_item_name <> r.recipe_name;

-- Uses the recipe's own ingredient first, then the lowest quality swaps
INSERT INTO DataUsed
SELECT recipe_id, item_id, item_name,
       per_craft * CASE WHEN crafts - used_before < enough_for THEN crafts - used_before ELSE enough_for END
FROM (
    SELECT c.recipe_id, c.item_id, c.item_name, c.per_craft, c.enough_for, d.crafts,
           SUM(c.enough_for) OVER (
               PARTITION BY c.recipe_id, c.ingredient_id
               ORDER BY CASE WHEN c.item_id = c.ingredient_id THEN 0 ELSE 1 END, c.per_craft DESC, c.item_id
           ) - c.enough_for AS used_before
    FROM CraftOptions c
    JOIN DataOutput d ON d.recipe_id = c.recipe_id
    WHERE c.enough_for >= 1
) options
WHERE crafts > used_before;

SELECT * FROM DataOutput;
SELECT * FROM DataBonus;
SELECT * FROM DataUsed;
SELECT * FROM DataMissing;

/*
SET @query = CONCAT(
  "SELECT * FROM DataOutput INTO OUTFILE '/exampleFilePath.../ScannerExport_",
  DATE_FORMAT(NOW(), '%Y%m%d_%H%i%s'),
  ".csv' FIELDS TERMINATED BY ',' ENCLOSED BY '\"' LINES TERMINATED BY '\n'"
);
PREPARE stmt FROM @query;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
*/
