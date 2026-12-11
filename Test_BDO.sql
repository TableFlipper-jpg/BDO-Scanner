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

-- Needs to read from CSV files, will likely need additional code to transfer data correctly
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
