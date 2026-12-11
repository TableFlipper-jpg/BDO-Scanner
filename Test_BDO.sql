-- DROP TABLE IF EXISTS Materials;
-- DROP TABLE IF EXISTS Recipes;
-- DROP TABLE IF EXISTS Recipe_Products;
-- DROP TABLE IF EXISTS UserInput;
DROP TABLE IF EXISTS DataOutput;

-- CREATE TABLE Materials(item_ID int PRIMARY KEY, item_name varchar(500), item_type varchar(500), item_group int, item_worth int);
-- CREATE TABLE Recipes(recipe_id text, recipe_name text, produced_item_name text, produced_item_id int, produced_amount decimal(4,2), ingredient_name text, ingredient_id int, ingredient_amount int);
-- CREATE TABLE Recipe_Products(item_ID int, item_name varchar(500));
-- CREATE TABLE UserInput(item int, quantity int);
CREATE TABLE DataOutput(item_id int, item_name text);

-- LOAD DATA LOCAL INFILE "/exampleFilePath.../Materials.something" INTO TABLE Materials;
-- LOAD DATA LOCAL INFILE "/exampleFilePath.../Recipes.something" INTO TABLE Recipes;
-- LOAD DATA LOCAL INFILE "/exampleFilePath.../Recipe_Products.something" INTO TABLE Recipe_Products;
-- LOAD DATA LOCAL INFILE "/exampleFilePath.../Screenshot_Data.something" INTO TABLE UserInput;

/* Alternatively for JSON files
SET @json = LOAD_FILE('/exampleFilePath.../Materials.json');
INSERT INTO Materials (item_ID, item_name, item_type, item_group, item_worth)
SELECT item_ID, item_name, item_type, item_group, item_worth
FROM JSON_TABLE(
    @json,
    '$.Materials[*]'
    COLUMNS (
        item_ID INT PATH '$.item_ID',
        item_name VARCHAR(500) PATH '$.item_name',
        item_type VARCHAR(500) PATH '$.item_type',
        item_group INT PATH '$.item_group',
        item_worth INT PATH '$.item_worth'
    )
) AS jt; */

-- Can't do LOAD_FILE on DBeaver as I'm using the school-given database and I don't have the perimissions
-- Probably has to be done with LOAD DATA LOCAL INFILE on server-side

DELETE FROM UserInput
WHERE item NOT IN (SELECT item_id FROM Materials);

INSERT INTO DataOutput
SELECT DISTINCT rp.item_ID, rp.item_name
FROM Recipe_Products rp
WHERE EXISTS (
    SELECT 1
    FROM Recipes r
    WHERE r.produced_item_id = rp.item_ID
)
AND EXISTS (
    SELECT 1
    FROM Recipes r2
    LEFT JOIN UserInput ui
        ON ui.item = r2.ingredient_id
    WHERE r2.produced_item_id = rp.item_ID
    GROUP BY r2.recipe_id
    HAVING SUM(
        CASE
            WHEN ui.item IS NULL
              OR ui.quantity < r2.ingredient_amount
            THEN 1
            ELSE 0
        END
    ) = 0
);

SELECT * FROM DataOutput;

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
