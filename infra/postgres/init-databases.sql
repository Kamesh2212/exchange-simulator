-- One database per service (runs once, on first start of the postgres volume)
CREATE DATABASE exchangedb;
CREATE DATABASE instrumentdb;
CREATE DATABASE marketdatadb;
CREATE DATABASE orderdb;
CREATE DATABASE portfoliodb;
